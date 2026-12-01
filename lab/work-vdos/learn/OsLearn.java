package ai.modell.eyes;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;

/**
 * Does Model L + the All Net learn an operating system's maths? The test reads the owner's own command stream (a shell history, read on
 * this laptop; only command names and the shape of each line are used, and no name is ever printed or saved).
 *
 * Every step, before it is taught, each learner says what the owner will run next, from the system strand: 8 genes of 8 numbers (the last
 * 4 commands, the last pair and three as one gene each, the mix of the last 12, the last line's shape). Then the teacher (here, what the
 * owner really ran; or that, wrong a set share of the time) teaches every learner the same label. So every score is on a step the learner
 * had not been taught: it learns as it goes, as vdos would.
 *
 * Learners: the vdos engine (per command 8 gene All Nets, a reader of Model L's knowledge and a judge All Net: the eyes app's Eyes class,
 * unchanged), its gene All Nets alone, its Model L reader alone, a plain reader of the same 64 numbers with no Model L (same lessons, same
 * rehearsals), and counting: the most frequent command, the bigram (most frequent follower of the last command) and the trigram, backing
 * off. Training wheels: a command a learner has offered right 10 times in a row graduates and would run by itself; a wrong run sends it
 * back. Forgetting: the first 30% of the stream is asked again (no lessons) when it has just been learned and at the end.
 *
 *   java -Xmx6g -cp cls ai.modell.eyes.OsLearn <history> <modell.bin> <out.json> [rehearsals 24] [teacher wrong share 0]
 */
public class OsLearn {
    static final Set<String> SUBS = new HashSet<>(Arrays.asList("git", "gh", "npm", "npx", "pnpm", "yarn", "docker", "brew", "pip", "pip3",
        "cargo", "go", "adb", "launchctl", "kubectl", "conda", "uv", "poetry", "systemctl", "xcrun", "swift", "flutter", "claude", "ollama",
        "gcloud", "aws", "heroku", "vercel", "render", "defaults"));
    static final Set<String> INTERPS = new HashSet<>(Arrays.asList("python", "python3", "node", "bash", "sh", "zsh", "ruby", "java", "deno", "bun"));
    static final Set<String> PREFIX = new HashSet<>(Arrays.asList("sudo", "time", "nohup", "exec", "command", "builtin", "noglob"));
    static final int GRADUATE = 10, WIN = 200;

    static final class Step { final String name; final float[] shape; Step(String n, float[] s) { name = n; shape = s; } }
    static int dropped = 0;

    /** the history as steps: zsh's own text (metafied bytes, continuation lines, optional time stamps), compound lines split at && || ; */
    static List<Step> read(Path f) throws IOException {
        final byte[] b = Files.readAllBytes(f);
        final StringBuilder sb = new StringBuilder(b.length);
        for (int i = 0; i < b.length; i++) { int c = b[i] & 0xff; if (c == 0x83 && i + 1 < b.length) c = (b[++i] & 0xff) ^ 0x20; sb.append((char) c); }
        final List<String> lines = new ArrayList<>(); final StringBuilder cur = new StringBuilder();
        for (String s : sb.toString().split("\n", -1)) {
            if (cur.length() == 0 && s.startsWith(": ")) { final int k = s.indexOf(';'); if (k > 2 && s.substring(2, k).matches("[0-9]+:[0-9]+")) s = s.substring(k + 1); }
            if (s.endsWith("\\")) { cur.append(s, 0, s.length() - 1).append(' '); continue; }
            cur.append(s); final String line = cur.toString().trim(); cur.setLength(0);
            if (!line.isEmpty()) lines.add(line);
        }
        final List<Step> out = new ArrayList<>(); String prev = null;
        for (String line : lines) for (String part : splitSteps(line)) { final Step st = parse(part, prev); if (st == null) { dropped++; continue; } out.add(st); prev = st.name; }
        return out;
    }
    static List<String> splitSteps(String line) {
        final List<String> parts = new ArrayList<>(); final StringBuilder cur = new StringBuilder(); char q = 0;
        for (int i = 0; i < line.length(); i++) {
            final char c = line.charAt(i);
            if (q != 0) { cur.append(c); if (c == q) q = 0; continue; }
            if (c == '\'' || c == '"') { q = c; cur.append(c); continue; }
            if (c == '\\' && i + 1 < line.length()) { cur.append(c).append(line.charAt(++i)); continue; }
            final boolean two = i + 1 < line.length() && line.charAt(i + 1) == c;
            if (c == ';' || (c == '&' && two) || (c == '|' && two)) { parts.add(cur.toString()); cur.setLength(0); if (c != ';') i++; continue; }
            cur.append(c);
        }
        parts.add(cur.toString());
        final List<String> out = new ArrayList<>(); for (String p : parts) if (!p.trim().isEmpty()) out.add(p.trim());
        return out;
    }
    static String base(String s) { s = s.replaceAll("^[\"'(]+|[\"');]+$", ""); final int k = s.lastIndexOf('/'); return k >= 0 ? s.substring(k + 1) : s; }
    static Step parse(String part, String prev) {
        final String[] t = part.trim().split("\\s+"); int i = 0;
        while (i < t.length && (t[i].matches("[A-Za-z_][A-Za-z0-9_]*=.*") || PREFIX.contains(t[i]))) i++;
        if (i >= t.length) return null;
        final String w = base(t[i]);
        if (w.isEmpty() || !w.matches("[A-Za-z0-9_][A-Za-z0-9_.+-]*")) return null;          // not a command: pasted text, a comment, a stray quote
        String name = w;
        if (SUBS.contains(w) && i + 1 < t.length && t[i + 1].matches("[a-z][a-z0-9:_-]*")) name = w + " " + t[i + 1];
        else if (INTERPS.contains(w) && i + 1 < t.length) {
            final String a = t[i + 1];
            if (a.equals("-m") && i + 2 < t.length && t[i + 2].matches("[A-Za-z0-9_.]+")) name = w + " -m " + t[i + 2];
            else if (a.matches(".*\\.(py|js|mjs|cjs|ts|sh|rb|java|jar)")) name = w + " " + base(a);
        }
        final int nargs = t.length - 1 - i; boolean path = false, flag = false;
        for (int k = i + 1; k < t.length; k++) { if (t[k].contains("/")) path = true; if (t[k].startsWith("-")) flag = true; }
        final float[] s = { Math.min(nargs, 6) / 3f - 1, part.contains("|") ? 1 : -1, part.matches(".*[<>].*") ? 1 : -1, path ? 1 : -1,
            flag ? 1 : -1, part.contains("http") ? 1 : -1, part.contains("'") || part.contains("\"") ? 1 : -1, name.equals(prev) ? 1 : -1 };
        return new Step(name, s);
    }

    /** a fixed random direction for a name (never learned), 8 numbers in [-1, 1] */
    static final Map<String, float[]> VEC = new HashMap<>();
    static float[] vec(String key) {
        return VEC.computeIfAbsent(key, k -> {
            long h = 0xcbf29ce484222325L; for (byte c : k.getBytes(StandardCharsets.UTF_8)) { h ^= (c & 0xff); h *= 0x100000001b3L; }
            final SplittableRandom r = new SplittableRandom(h); final float[] v = new float[8];
            for (int i = 0; i < 8; i++) v[i] = (float) (r.nextDouble() * 2 - 1);
            return v;
        });
    }
    static void put(float[] d, int g, float[] v) { if (v != null) System.arraycopy(v, 0, d, g * 8, 8); }
    /** the system strand before step t: 8 genes of 8 numbers */
    static float[] strand(List<Step> s, int t) {
        final float[] d = new float[64];
        final String c1 = t >= 1 ? s.get(t - 1).name : null, c2 = t >= 2 ? s.get(t - 2).name : null, c3 = t >= 3 ? s.get(t - 3).name : null, c4 = t >= 4 ? s.get(t - 4).name : null;
        put(d, 0, c1 == null ? null : vec(c1)); put(d, 1, c2 == null ? null : vec(c2)); put(d, 2, c3 == null ? null : vec(c3)); put(d, 3, c4 == null ? null : vec(c4));
        put(d, 4, c2 == null ? null : vec(c1 + "\u0001" + c2));
        put(d, 5, c3 == null ? null : vec(c1 + "\u0001" + c2 + "\u0001" + c3));
        final float[] mix = new float[8]; int n = 0;
        for (int k = t - 1; k >= Math.max(0, t - 12); k--) { final float[] v = vec(s.get(k).name); for (int i = 0; i < 8; i++) mix[i] += v[i]; n++; }
        if (n > 0) { for (int i = 0; i < 8; i++) mix[i] = (float) Math.max(-1, Math.min(1, mix[i] / Math.sqrt(n))); put(d, 6, mix); }
        put(d, 7, t >= 1 ? s.get(t - 1).shape : null);
        return d;
    }

    /** a plain reader of the same 64 numbers (no Model L, no All Net): NLMS per command, the same rehearsal schedule as Eyes.learn */
    static final class Plain {
        final List<float[]> w = new ArrayList<>(); final List<String> names = new ArrayList<>(); final Map<String, Integer> idx = new HashMap<>();
        final List<float[]> xs = new ArrayList<>(); final List<Integer> ys = new ArrayList<>(); final int[] rng = {20261201};
        int index(String n) { final Integer i = idx.get(n); if (i != null) return i; idx.put(n, names.size()); names.add(n); w.add(new float[65]); return names.size() - 1; }
        double[] scores(float[] x) { final double[] s = new double[names.size()]; for (int o = 0; o < s.length; o++) { final float[] ww = w.get(o); double d = ww[64]; for (int i = 0; i < 64; i++) d += ww[i] * x[i]; s[o] = d; } return s; }
        void teach(float[] x, int me) {
            double kk = 1; for (float v : x) kk += v * v;
            for (int o = 0; o < names.size(); o++) { final float[] ww = w.get(o); double d = ww[64]; for (int i = 0; i < 64; i++) d += ww[i] * x[i]; final double st = 0.5 * ((o == me ? 1 : 0) - d) / kk; for (int i = 0; i < 64; i++) ww[i] += st * x[i]; ww[64] += st; }
        }
        void learn(float[] x, String name, int rounds) {
            final int me = index(name); xs.add(x); ys.add(me);
            for (int r = 0; r < rounds; r++) {
                int k = xs.size() - 1;
                if (r > 0 && r % 2 == 1) { int c = 0; for (int y : ys) if (y == me) c++; int j = Math.floorMod(AllNet.rnd(rng), c); for (int q = 0; q < ys.size(); q++) if (ys.get(q) == me && j-- == 0) { k = q; break; } }
                else if (r > 0) k = Math.floorMod(AllNet.rnd(rng), xs.size());
                teach(xs.get(k), ys.get(k));
            }
        }
    }

    /** counting what followed: the most frequent command, the bigram, the trigram; each backs off to the one below for empty places */
    static final class Counts {
        final Map<String, int[]> uni = new HashMap<>(); final Map<String, Map<String, int[]>> bi = new HashMap<>(), tri = new HashMap<>(); int clock;
        static void bump(Map<String, int[]> m, String k, int clock) { final int[] c = m.computeIfAbsent(k, x -> new int[2]); c[0]++; c[1] = clock; }
        void learn(String c1, String c2, String next) {
            clock++; bump(uni, next, clock);
            if (c1 != null) bump(bi.computeIfAbsent(c1, x -> new HashMap<>()), next, clock);
            if (c1 != null && c2 != null) bump(tri.computeIfAbsent(c1 + "\u0001" + c2, x -> new HashMap<>()), next, clock);
        }
        static List<String> best(Map<String, int[]> m) {
            final List<String> l = new ArrayList<>(m.keySet());
            l.sort((p, q) -> { final int[] a = m.get(p), b = m.get(q); return a[0] != b[0] ? b[0] - a[0] : b[1] - a[1]; });
            return l;
        }
        List<String> predict(String c1, String c2, int order) {
            final List<String> out = new ArrayList<>();
            if (order >= 3 && c1 != null && c2 != null) { final Map<String, int[]> m = tri.get(c1 + "\u0001" + c2); if (m != null) for (String x : best(m)) if (out.size() < 3 && !out.contains(x)) out.add(x); }
            if (order >= 2 && c1 != null) { final Map<String, int[]> m = bi.get(c1); if (m != null) for (String x : best(m)) if (out.size() < 3 && !out.contains(x)) out.add(x); }
            for (String x : best(uni)) { if (out.size() >= 3) break; if (!out.contains(x)) out.add(x); }
            return out;
        }
    }

    /** training wheels: 10 right offers in a row and a command runs by itself; one wrong run and it goes back */
    static final class Wheels {
        final Map<String, Integer> streak = new HashMap<>(); final Set<String> grad = new HashSet<>();
        int auto, autoRight, teacher, wAuto, wAutoRight, wSteps;
        void step(String guess, String truth) {
            wSteps++;
            if (guess != null && grad.contains(guess)) {
                auto++; wAuto++;
                if (guess.equals(truth)) { autoRight++; wAutoRight++; } else { grad.remove(guess); streak.put(guess, 0); }
                return;
            }
            teacher++;
            if (guess == null) return;
            if (guess.equals(truth)) { if (streak.merge(guess, 1, Integer::sum) >= GRADUATE) grad.add(guess); } else streak.put(guess, 0);
        }
        String window() { final String r = String.format("%.0f%% %s", 100.0 * (wSteps - wAuto) / Math.max(1, wSteps), wAuto == 0 ? "(no runs)" : String.format("(runs right %.0f%%)", 100.0 * wAutoRight / wAuto)); return r; }
        double[] windowNums() { final double[] r = { (double) (wSteps - wAuto) / Math.max(1, wSteps), wAuto, wAuto == 0 ? -1 : (double) wAutoRight / wAuto }; wAuto = wAutoRight = wSteps = 0; return r; }
    }

    static int[] topk(double[] v, int k) {
        final Integer[] idx = new Integer[v.length]; for (int i = 0; i < v.length; i++) idx[i] = i;
        Arrays.sort(idx, (p, q) -> Double.compare(v[q], v[p]));
        final int m = Math.min(k, v.length); final int[] r = new int[m]; for (int i = 0; i < m; i++) r[i] = idx[i]; return r;
    }
    static List<String> names(List<String> all, int[] idx) { final List<String> l = new ArrayList<>(); for (int i : idx) l.add(all.get(i)); return l; }
    static boolean hit(List<String> l, String truth, int k) { if (l == null) return false; for (int i = 0; i < Math.min(k, l.size()); i++) if (l.get(i).equals(truth)) return true; return false; }

    static final String[] M = {"Model L + All Nets (the vdos engine)", "  its gene All Nets alone", "  its Model L reader alone", "plain reader, no Model L", "counting: most frequent", "counting: bigram", "counting: trigram", "handover: Model L first, All Nets take over"};
    static final String[] KEY = {"engine", "gene_allnets", "modell_reader", "plain_reader", "most_frequent", "bigram", "trigram", "handover"};
    /** the handover: per command, how often each side's offer of it was right; Model L answers until the command's All Nets are surer */
    static final Map<String, int[]> TRUST_A = new HashMap<>(), TRUST_L = new HashMap<>();
    static double trust(Map<String, int[]> m, String c) { final int[] v = m.get(c); return v == null ? 0.5 : (v[1] + 1.0) / (v[0] + 2.0); }
    static final int[] AGE = {1, 3, 6, 11, 26};
    static int bucket(int age) { int b = 0; while (b + 1 < AGE.length && age >= AGE[b + 1]) b++; return b; }

    public static void main(String[] a) throws Exception {
        final Path hist = Paths.get(a[0]); final String mlPath = a[1], outPath = a[2];
        final int rounds = a.length > 3 ? Integer.parseInt(a[3]) : 24; final double noise = a.length > 4 ? Double.parseDouble(a[4]) : 0;
        final List<Step> s = read(hist); final int N = s.size();
        final Set<String> distinct = new HashSet<>(); for (Step st : s) distinct.add(st.name);
        System.out.printf("history: %d steps (%d lines were not commands), %d different commands; rehearsals %d, teacher wrong %.0f%%%n", N, dropped, distinct.size(), rounds, 100 * noise);

        final ModelL ml = new ModelL(new FileInputStream(mlPath), Runtime.getRuntime().availableProcessors());
        final Eyes eyes = new Eyes(ml); eyes.rounds = rounds;
        final Plain plain = new Plain(); final Counts counts = new Counts();
        final Wheels[] wheels = {new Wheels(), new Wheels(), new Wheels()};   // engine, bigram, trigram
        final String[] WK = {"engine", "bigram", "trigram"};
        final int[][] hits = new int[M.length][4];                           // top-1, top-3, top-1 known, top-3 known
        final int[][] winHits = new int[M.length][2]; int winN = 0;
        final List<double[]> winRows = new ArrayList<>(); final List<double[][]> winWheels = new ArrayList<>();
        final Map<String, Integer> timesSeen = new HashMap<>(); final int[][] ageHits = new int[M.length][AGE.length]; final int[] ageN = new int[AGE.length];
        int known = 0, unseen = 0; final Set<String> seen = new HashSet<>(); final List<String> seenList = new ArrayList<>();
        final SplittableRandom nr = new SplittableRandom(7);
        final float[][] D = new float[N][], K = new float[N][];
        long tKnow = 0, tAsk = 0, tLearn = 0; int nAsk = 0;
        final int t1 = (int) (0.3 * N); double[] midReplay = null;
        final long start = System.nanoTime();

        for (int t = 0; t < N; t++) {
            final String truth = s.get(t).name; final boolean isKnown = seen.contains(truth);
            D[t] = strand(s, t);
            long c0 = System.nanoTime(); K[t] = eyes.know(D[t]); tKnow += System.nanoTime() - c0;
            final List<String>[] p = predictAll(eyes, plain, counts, s, D[t], K[t], t);
            if (!eyes.names.isEmpty()) { tAsk += lastAsk; nAsk++; }
            for (int m = 0; m < M.length; m++) {
                final boolean h1 = hit(p[m], truth, 1), h3 = hit(p[m], truth, 3);
                if (h1) { hits[m][0]++; winHits[m][0]++; } if (h3) { hits[m][1]++; winHits[m][1]++; }
                if (isKnown) { if (h1) hits[m][2]++; if (h3) hits[m][3]++; }
            }
            if (isKnown) known++; else unseen++;
            final int age = timesSeen.getOrDefault(truth, 0);
            if (age >= 1) { final int b = bucket(age); ageN[b]++; for (int m = 0; m < M.length; m++) if (hit(p[m], truth, 1)) ageHits[m][b]++; }
            timesSeen.merge(truth, 1, Integer::sum);
            if (p[1] != null && !p[1].isEmpty()) { final int[] v = TRUST_A.computeIfAbsent(p[1].get(0), x -> new int[2]); v[0]++; if (p[1].get(0).equals(truth)) v[1]++; }
            if (p[2] != null && !p[2].isEmpty()) { final int[] v = TRUST_L.computeIfAbsent(p[2].get(0), x -> new int[2]); v[0]++; if (p[2].get(0).equals(truth)) v[1]++; }
            wheels[0].step(first(p[0]), truth); wheels[1].step(first(p[5]), truth); wheels[2].step(first(p[6]), truth);
            String label = truth;
            if (noise > 0 && seenList.size() > 1 && nr.nextDouble() < noise) { do label = seenList.get(nr.nextInt(seenList.size())); while (label.equals(truth)); }
            final String c1 = t >= 1 ? s.get(t - 1).name : null, c2 = t >= 2 ? s.get(t - 2).name : null;
            c0 = System.nanoTime(); eyes.learn(D[t], K[t], label); tLearn += System.nanoTime() - c0;
            plain.learn(D[t], label, rounds); counts.learn(c1, c2, label);
            if (seen.add(truth)) seenList.add(truth);
            winN++;
            if (winN == WIN || t == N - 1) {
                final double[] row = new double[M.length * 2 + 1]; row[0] = t + 1;
                for (int m = 0; m < M.length; m++) { row[1 + 2 * m] = (double) winHits[m][0] / winN; row[2 + 2 * m] = (double) winHits[m][1] / winN; winHits[m][0] = winHits[m][1] = 0; }
                final double[][] ww = new double[3][]; for (int w = 0; w < 3; w++) ww[w] = wheels[w].windowNums();
                winRows.add(row); winWheels.add(ww);
                System.out.printf("steps %4d-%4d  top-1: engine %4.1f%%  gene All Nets %4.1f%%  Model L reader %4.1f%%  plain %4.1f%%  bigram %4.1f%%  trigram %4.1f%%  handover %4.1f%% | needed the teacher: engine %.0f%%, bigram %.0f%%   (%.0f s)%n",
                    t + 2 - winN, t + 1, 100 * row[1], 100 * row[3], 100 * row[5], 100 * row[7], 100 * row[11], 100 * row[13], 100 * row[15], 100 * ww[0][0], 100 * ww[1][0], (System.nanoTime() - start) / 1e9);
                winN = 0;
            }
            if (t + 1 == t1) midReplay = replay(eyes, plain, counts, s, D, K, t1);
        }
        final double[] endReplay = replay(eyes, plain, counts, s, D, K, t1);

        System.out.printf("%nall %d steps, every prediction made before its lesson (%d steps, %.1f%%, were a command never seen before: nobody can name those)%n", N, unseen, 100.0 * unseen / N);
        System.out.printf("%-38s %7s %7s   %s%n", "", "top-1", "top-3", "on commands seen before: top-1 / top-3");
        for (int m = 0; m < M.length; m++) System.out.printf("%-38s %6.1f%% %6.1f%%   %5.1f%% / %5.1f%%%n", M[m], 100.0 * hits[m][0] / N, 100.0 * hits[m][1] / N, 100.0 * hits[m][2] / Math.max(1, known), 100.0 * hits[m][3] / Math.max(1, known));
        System.out.printf("%nby how many times the command had been seen before (top-1):%n  %-38s", "");
        final String[] AL = {"1-2", "3-5", "6-10", "11-25", "26+"};
        for (int b = 0; b < AGE.length; b++) System.out.printf(" %7s", AL[b] + "x");
        System.out.printf("%n  %-38s", "steps"); for (int b = 0; b < AGE.length; b++) System.out.printf(" %7d", ageN[b]); System.out.println();
        for (int m : new int[]{2, 1, 7, 0, 6}) { System.out.printf("  %-38s", M[m]); for (int b = 0; b < AGE.length; b++) System.out.printf(" %6.1f%%", 100.0 * ageHits[m][b] / Math.max(1, ageN[b])); System.out.println(); }
        System.out.printf("%ntraining wheels (graduate after %d right offers in a row; one wrong run sends a command back):%n", GRADUATE);
        for (int w = 0; w < 3; w++) System.out.printf("  %-8s ran by itself on %4.1f%% of all steps, right %5.1f%% of those; %d commands graduated at the end%n", WK[w], 100.0 * wheels[w].auto / N, 100.0 * wheels[w].autoRight / Math.max(1, wheels[w].auto), wheels[w].grad.size());
        System.out.printf("%nforgetting: the first %d steps asked again with no lessons, right after learning them and at the end (top-1):%n", t1);
        final int[] show = {0, 1, 2, 7, 3, 5, 6};
        for (int m : show) System.out.printf("  %-38s %5.1f%% -> %5.1f%%%n", M[m], 100 * midReplay[m], 100 * endReplay[m]);
        System.out.printf("%ntime: Model L's 8 looks %.1f ms a step (all cores), an answer from every learner %.1f ms, a lesson with %d rehearsals %.0f ms (one core); %d commands known at the end; total %.0f s%n",
            tKnow / 1e6 / N, tAsk / 1e6 / Math.max(1, nAsk), rounds, tLearn / 1e6 / N, eyes.names.size(), (System.nanoTime() - start) / 1e9);

        try (PrintWriter o = new PrintWriter(outPath, "UTF-8")) {
            final StringBuilder j = new StringBuilder("{\n");
            j.append(String.format("  \"steps\": %d, \"not_commands\": %d, \"different_commands\": %d, \"never_seen_before\": %d, \"rehearsals\": %d, \"teacher_wrong\": %.3f, \"graduate_after\": %d,%n", N, dropped, distinct.size(), unseen, rounds, noise, GRADUATE));
            j.append("  \"overall\": {");
            for (int m = 0; m < M.length; m++) j.append(String.format("%s\"%s\": {\"top1\": %.4f, \"top3\": %.4f, \"top1_seen\": %.4f, \"top3_seen\": %.4f}", m == 0 ? "" : ", ", KEY[m], (double) hits[m][0] / N, (double) hits[m][1] / N, (double) hits[m][2] / Math.max(1, known), (double) hits[m][3] / Math.max(1, known)));
            j.append("},\n  \"windows\": [");
            for (int r = 0; r < winRows.size(); r++) {
                final double[] row = winRows.get(r); final double[][] ww = winWheels.get(r);
                j.append(r == 0 ? "\n    " : ",\n    ").append(String.format("{\"to_step\": %d", (int) row[0]));
                for (int m = 0; m < M.length; m++) j.append(String.format(", \"%s_top1\": %.4f, \"%s_top3\": %.4f", KEY[m], row[1 + 2 * m], KEY[m], row[2 + 2 * m]));
                for (int w = 0; w < 3; w++) j.append(String.format(", \"%s_needed_teacher\": %.4f, \"%s_runs\": %d, \"%s_runs_right\": %.4f", WK[w], ww[w][0], WK[w], (int) ww[w][1], WK[w], ww[w][2]));
                j.append("}");
            }
            j.append("\n  ],\n  \"wheels\": {");
            for (int w = 0; w < 3; w++) j.append(String.format("%s\"%s\": {\"ran_alone_share\": %.4f, \"runs_right\": %.4f, \"graduated_at_end\": %d}", w == 0 ? "" : ", ", WK[w], (double) wheels[w].auto / N, (double) wheels[w].autoRight / Math.max(1, wheels[w].auto), wheels[w].grad.size()));
            j.append("},\n  \"by_age\": {\"buckets\": [\"1-2\", \"3-5\", \"6-10\", \"11-25\", \"26+\"], \"steps\": ").append(Arrays.toString(ageN));
            for (int m = 0; m < M.length; m++) { j.append(", \"").append(KEY[m]).append("\": ["); for (int b = 0; b < AGE.length; b++) j.append(b == 0 ? "" : ", ").append(String.format("%.4f", (double) ageHits[m][b] / Math.max(1, ageN[b]))); j.append("]"); }
            j.append("},\n  \"forgetting_first_steps\": ").append(t1).append(", \"forgetting\": {");
            for (int i = 0; i < show.length; i++) j.append(String.format("%s\"%s\": [%.4f, %.4f]", i == 0 ? "" : ", ", KEY[show[i]], midReplay[show[i]], endReplay[show[i]]));
            j.append(String.format("},%n  \"ms\": {\"modell_looks\": %.2f, \"answer\": %.2f, \"lesson\": %.1f}, \"seconds\": %.0f%n}%n", tKnow / 1e6 / N, tAsk / 1e6 / Math.max(1, nAsk), tLearn / 1e6 / N, (System.nanoTime() - start) / 1e9));
            o.print(j);
        }
        ml.close();
    }

    static long lastAsk;
    @SuppressWarnings("unchecked")
    static List<String>[] predictAll(Eyes eyes, Plain plain, Counts counts, List<Step> s, float[] d, float[] k, int t) {
        final List<String>[] p = new List[M.length];
        final long c0 = System.nanoTime();
        if (!eyes.names.isEmpty()) {
            final Eyes.Answer ans = eyes.identify(d, k);
            p[0] = names(eyes.names, ans.top); p[1] = names(eyes.names, topk(ans.genes, 3)); p[2] = names(eyes.names, topk(ans.model, 3));
        }
        if (!plain.names.isEmpty()) p[3] = names(plain.names, topk(plain.scores(d), 3));
        if (p[1] != null && p[2] != null && !p[1].isEmpty() && !p[2].isEmpty()) {
            final String A = p[1].get(0), L = p[2].get(0);
            final boolean useA = !A.equals(L) && trust(TRUST_A, A) > trust(TRUST_L, L);
            final List<String> lead = useA ? p[1] : p[2], other = useA ? p[2] : p[1], h = new ArrayList<>();
            h.add(lead.get(0)); if (!h.contains(other.get(0))) h.add(other.get(0));
            for (String x : lead) if (h.size() < 3 && !h.contains(x)) h.add(x);
            for (String x : other) if (h.size() < 3 && !h.contains(x)) h.add(x);
            p[7] = h;
        }
        lastAsk = System.nanoTime() - c0;
        final String c1 = t >= 1 ? s.get(t - 1).name : null, c2 = t >= 2 ? s.get(t - 2).name : null;
        if (!counts.uni.isEmpty()) { p[4] = counts.predict(c1, c2, 1); p[5] = counts.predict(c1, c2, 2); p[6] = counts.predict(c1, c2, 3); }
        return p;
    }
    static String first(List<String> l) { return l == null || l.isEmpty() ? null : l.get(0); }
    /** the first t1 steps asked again, no lessons: top-1 right per learner */
    static double[] replay(Eyes eyes, Plain plain, Counts counts, List<Step> s, float[][] D, float[][] K, int t1) {
        final double[] r = new double[M.length];
        for (int t = 0; t < t1; t++) { final List<String>[] p = predictAll(eyes, plain, counts, s, D[t], K[t], t); for (int m = 0; m < M.length; m++) if (hit(p[m], s.get(t).name, 1)) r[m]++; }
        for (int m = 0; m < M.length; m++) r[m] /= t1;
        return r;
    }
}
