package ai.modell.eyes;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * vdos's brain. A request (text from on-device speech) becomes a strand: local sentence numbers (MiniLM, 384, from the embed helper) turned
 * by a fixed random projection into 8 genes of 8 numbers. Model L reads the strand (8 looks); every command has its own All Nets and its
 * own reader of Model L's knowledge (the eyes engine, unchanged).
 *
 * Who answers (the owner's design; on their shell history it beat the photo judge, 36.6% vs 32.7% first guess):
 *   Model L, the generalist, answers a command straight away; the command's All Nets, the perfectionists, take over once their offers of
 *   it have been right more often than Model L's. A command whose All Nets were right GRADUATE times in a row runs by itself if it is safe.
 *   Nothing close (Model L's knowledge far from every command's lessons): the teacher, Claude through the Claude CLI.
 * Only argv from the command book runs, never a shell. Every recipe the teacher proposes is checked here and needs a click.
 *
 *   java -cp cls ai.modell.eyes.Brain --modell modell.bin --embed vdos-embed --book commands.json --root ~/aiml [--port 8996]
 */
public class Brain {
    static Path STATE = Paths.get(System.getProperty("user.home"), ".vdos");
    static boolean DRY = false;                                                              // --dry-run 1: say what would run, run nothing
    static final Object LOCK = new Object(), EMBED = new Object();
    static int PORT = 8996, GRADUATE = 5;
    static String TEACHER = "http://127.0.0.1:8997", TOKEN;
    static double TAU = 0.8;
    static Path root, bookPath;
    static String CONTACTS;                                                                  // the contacts helper (Mac Contacts, local)
    static ModelL ml;
    static Eyes eyes;
    static List<Map<String, Object>> book = new ArrayList<>();
    static float[][] R;
    static Process embedP;
    static BufferedWriter embedW;
    static BufferedReader embedR;
    static final Map<String, int[]> trustA = new HashMap<>(), trustL = new HashMap<>();     // offers of a command, offers that were right
    static final Map<String, Integer> streak = new HashMap<>();
    static final Set<String> grad = new HashSet<>();
    static final Map<String, Pending> pending = new ConcurrentHashMap<>();
    static final LinkedHashMap<String, String> recent = new LinkedHashMap<>();               // who answered each of the last 20 requests
    static String seedCheck = "", tauNote = "";
    static final ExecutorService saver = Executors.newSingleThreadExecutor();
    static final String[] PROBES = {"what is the capital of france", "write a poem about the rain", "who won the cricket match yesterday",
        "how do I cook pasta", "translate good morning into hindi", "tell me a joke", "what is quantum computing",
        "remind me to call my mother at six", "order a pizza for dinner", "explain how a neural network learns"};

    static final class Pending {
        final String id = Long.toHexString(new SecureRandom().nextLong()); final long at = System.currentTimeMillis();
        String text, command, who, A, L, slot, risk, req;
        float[] st, k;
        List<String> argv = new ArrayList<>(), rejected = new ArrayList<>(), phrases = new ArrayList<>();
        Map<String, Object> recipe;
        boolean auto;
    }
    static final class Decision { String pick, who, A, L; double sim = -1; boolean useA, agree; }

    public static void main(String[] a) throws Exception {
        final Map<String, String> o = new HashMap<>();
        for (int i = 0; i + 1 < a.length; i += 2) o.put(a[i].replaceFirst("^--", ""), a[i + 1]);
        PORT = Integer.parseInt(o.getOrDefault("port", "8996"));
        TEACHER = o.getOrDefault("teacher", TEACHER);
        GRADUATE = Integer.parseInt(o.getOrDefault("graduate", "5"));
        CONTACTS = o.get("contacts");
        MAP = o.getOrDefault("map", MAP);
        FILES_ONLY = o.get("files-only");                                    // tests: find files only in this folder
        root = Paths.get(o.getOrDefault("root", System.getProperty("user.home")));
        if (o.containsKey("state")) STATE = Paths.get(o.get("state"));
        DRY = "1".equals(o.get("dry-run"));
        Files.createDirectories(STATE);
        TOKEN = token();
        bookPath = STATE.resolve("commands.json");
        if (!Files.exists(bookPath)) Files.copy(Paths.get(o.get("book")), bookPath);
        book = loadBook(bookPath);
        startEmbed(o.get("embed"));
        ml = new ModelL(new FileInputStream(o.get("modell")), Math.max(2, Runtime.getRuntime().availableProcessors() - 2));
        final Path eb = STATE.resolve("eyes.bin"), bj = STATE.resolve("brain.json");
        if (Files.exists(eb) && Files.exists(bj)) { eyes = Eyes.load(eb.toFile(), ml); loadBrain(bj); System.out.println("brain: loaded " + eyes.names.size() + " commands"); }
        else { eyes = new Eyes(ml); seed(); save(); }
        gramInit();
        macWarm();
        loadRecentSends();
        final HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", PORT), 0);
        s.createContext("/", Brain::handle);
        s.setExecutor(Executors.newFixedThreadPool(8));
        s.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { if (embedP != null) embedP.destroy(); }));
        System.out.println(String.format("brain on 127.0.0.1:%d, %d commands, tau %.3f", PORT, eyes.names.size(), TAU));
    }

    // ---- the strand -------------------------------------------------------------------------------------------------------------------
    static String token() throws IOException {
        final Path f = STATE.resolve("token");
        if (!Files.exists(f)) {
            final byte[] b = new byte[24]; new SecureRandom().nextBytes(b);
            final StringBuilder sb = new StringBuilder(); for (byte x : b) sb.append(String.format("%02x", x));
            Files.writeString(f, sb.toString());
            try { Files.setPosixFilePermissions(f, PosixFilePermissions.fromString("rw-------")); } catch (Exception e) { /* not POSIX */ }
        }
        return Files.readString(f).trim();
    }
    static void startEmbed(String path) throws IOException {
        embedP = new ProcessBuilder(path.trim().split("\\s+")).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        embedW = new BufferedWriter(new OutputStreamWriter(embedP.getOutputStream(), StandardCharsets.UTF_8));
        embedR = new BufferedReader(new InputStreamReader(embedP.getInputStream(), StandardCharsets.UTF_8));
    }
    /** the sentence numbers for this text from the local embedding helper (zeros if it has none) */
    static double[] embed(String text) throws IOException {
        synchronized (EMBED) {
            embedW.write(text.replace('\n', ' ').replace('\r', ' ')); embedW.newLine(); embedW.flush();
            final String line = embedR.readLine();
            if (line == null || line.startsWith("NONE")) return new double[R == null ? 384 : R[0].length];
            final String[] p = line.trim().split(" "); final double[] v = new double[p.length];
            for (int i = 0; i < p.length; i++) v[i] = Double.parseDouble(p[i]);
            return v;
        }
    }
    static float[][] projection(int n, int d, long seed) {
        final Random r = new Random(seed); final float[][] m = new float[n][d];
        for (int i = 0; i < n; i++) for (int j = 0; j < d; j++) m[i][j] = (float) r.nextGaussian();
        return m;
    }
    /** 8 genes of 8 numbers in (-1, 1): a fixed random projection of the unit-length sentence numbers, through tanh (never learned) */
    static float[] strand(double[] v) {
        if (R == null || R[0].length != v.length) R = projection(64, v.length, 20261201L);
        double nn = 1e-12; for (double x : v) nn += x * x; nn = Math.sqrt(nn);
        final float[] st = new float[64];
        for (int i = 0; i < 64; i++) { double z = 0; for (int j = 0; j < v.length; j++) z += R[i][j] * v[j]; st[i] = (float) Math.tanh(z / nn); }
        return st;
    }
    static boolean blank(double[] v) { for (double x : v) if (x != 0) return false; return true; }

    // ---- deciding ---------------------------------------------------------------------------------------------------------------------
    static double trust(Map<String, int[]> m, String c) { final int[] v = m.get(c); return v == null ? 0.5 : (v[1] + 1.0) / (v[0] + 2.0); }
    static int argmax(double[] x) { int b = 0; for (int i = 1; i < x.length; i++) if (x[i] > x[b]) b = i; return b; }
    /** Model L first; the All Nets take over a command once they have been right about it more often than Model L */
    static Decision decide(float[] st, float[] k) {
        final Decision d = new Decision();
        if (eyes.names.isEmpty()) return d;
        final Eyes.Answer ans = eyes.identify(st, k);
        d.A = eyes.names.get(argmax(ans.genes)); d.L = eyes.names.get(argmax(ans.model));
        d.agree = d.A.equals(d.L);
        d.useA = !d.agree && trust(trustA, d.A) > trust(trustL, d.L);
        d.pick = d.useA ? d.A : d.L;
        d.who = d.useA || (d.agree && grad.contains(d.A)) ? "All Net" : "Model L";
        if (!guardOk(d.pick, lastText)) {                                // the pick fails the meeting/message check: Model L's best one that passes
            final Integer[] idx = new Integer[eyes.names.size()]; for (int i = 0; i < idx.length; i++) idx[i] = i;
            java.util.Arrays.sort(idx, (x, y) -> Double.compare(ans.model[y], ans.model[x]));
            String alt = null; for (int i : idx) { final String n = eyes.names.get(i); if (cmd(n) != null && guardOk(n, lastText)) { alt = n; break; } }
            if (alt != null) { d.pick = alt; d.who = "Model L"; d.useA = false; d.agree = false; }
        }
        d.sim = eyes.sim(k, eyes.names.indexOf(d.pick));
        return d;
    }
    /** who answered request `req`; a request that went on to the teacher (after "Not that" or "wrong") is marked again as the teacher's */
    static volatile String lastText = "";
    static final java.util.regex.Pattern MUSIC = java.util.regex.Pattern.compile("(?i)\\b(play|song|songs|music|spotify|listen|put on|track|album|playlist)\\b");
    static final java.util.regex.Pattern MUSIC_ONLY = java.util.regex.Pattern.compile("(?i)\\b(spotify|playlist)\\b");
    static final java.util.regex.Pattern MEETING = java.util.regex.Pattern.compile("(?i)\\b(meet|meeting|meetings|video call|call link|zoom)\\b");
    /** a command that makes or shares a meeting needs a meeting word in the request; a plain WhatsApp message must not have one */
    static boolean guardOk(String name, String text) {
        final Map<String, Object> c = cmd(name); if (c == null) return true;
        final List<String> a = strs(c.get("argv")); if (a.isEmpty()) return true;
        final boolean meeting = MEETING.matcher(text).find();
        if (a.get(0).equals("vdos:meet-share") || a.get(0).equals("vdos:meet-new") || a.get(0).equals("vdos:whatsapp")) return meeting;
        if (a.get(0).equals("vdos:whatsapp-message")) return !meeting && !MUSIC_ONLY.matcher(text).find();
        if (a.get(0).equals("vdos:spotify-play")) return MUSIC.matcher(text).find();
        return true;
    }
    static void record(String req, String who) {
        synchronized (recent) { recent.remove(req); recent.put(req, who); while (recent.size() > 20) recent.remove(recent.keySet().iterator().next()); }
    }

    static Map<String, Object> hear(String text) throws IOException {
        text = text.trim();
        if ("finder".equals(CONTEXT.get()) && text.toLowerCase().matches(".*\\b(?:g ?mail|e-?mail|mail)\\b.*")) {
            final Map<String, Object> a = new LinkedHashMap<>(); a.put("tier", "modell"); a.put("who", "vdos"); a.put("kind", "answer");
            a.put("text", "Sending files by Gmail isn't set up yet. Say \u201cWhatsApp it to\u201d and a name."); return a;
        }
        final String req = Long.toHexString(new SecureRandom().nextLong());
        // "next" while people are still waiting for the link: the next one, without guessing
        if (text.toLowerCase().replaceAll("[^a-z ]", "").trim().matches("(?:ok |okay |and |now )?(?:next|next one|next person|send next|send to the next one|continue)(?: please)?")) {
            final boolean waiting; synchronized (waQueue) { waiting = !waQueue.isEmpty(); }
            if (waiting) {
                final Map<String, Object> out = new LinkedHashMap<>();
                out.put("tier", "modell"); out.put("who", "vdos"); out.put("kind", "command"); out.put("command", "next on whatsapp"); out.put("auto", false);
                out.put("output", whatsappNext().get("output"));
                return out;
            }
        }
        final String[] ask = askNumber; askNumber = null;
        if (ask != null && text.replaceAll("[^0-9]", "").length() >= 10) {
            final Map<String, Object> saved = saveContact(ask[0] + " " + text.replaceAll("[^0-9+ ]", " ").trim());
            final Map<String, Object> out = new LinkedHashMap<>();
            out.put("tier", "modell"); out.put("who", "vdos"); out.put("kind", "command"); out.put("command", "save " + ask[0]); out.put("auto", false);
            if (!Integer.valueOf(0).equals(saved.get("exit"))) { out.put("output", saved.get("output")); return out; }
            final String num = phone(text.replaceAll("[^0-9+]", ""));
            synchronized (waQueue) { waQueue.addFirst(new String[]{cap(ask[0]), num, ask[1]}); }
            out.put("output", saved.get("output") + "\n" + whatsappNext().get("output"));
            event("saved a number for a named person and opened their chat");
            return out;
        }
        { final Map<String, Object> rr = replyDialog(text); if (rr != null) return rr; }
        { final Map<String, Object> pk = pickFile(text); if (pk != null) return pk; }
        { final Map<String, Object> g = grammarHear(text, req); if (g != null) return g; }    // the grammar first; whole tasks only if it cannot
        lastText = text;
        final double[] v = embed(text);
        final float[] st = strand(v);
        final Decision d;
        final float[] k;
        Pending auto = null;
        synchronized (LOCK) {
            k = eyes.know(st);
            d = blank(v) ? new Decision() : decide(st, k);
            final Map<String, Object> c = d.pick == null ? null : cmd(d.pick);
            if (c != null && d.sim >= TAU) {
                final Pending p = new Pending();
                p.text = text; p.st = st; p.k = k; p.command = d.pick; p.who = d.who; p.A = d.A; p.L = d.L; p.req = req;
                p.slot = slotFor(c, text); p.argv = resolve(c, p.slot); p.risk = risk(p.argv, String.valueOf(c.get("risk")));
                final boolean ready = grad.contains(d.pick) && (d.useA || d.agree) && "safe".equals(p.risk);
                record(req, ready ? "allnet" : "modell");
                final Map<String, Object> out = new LinkedHashMap<>();
                out.put("id", p.id); out.put("tier", ready ? "allnet" : "modell"); out.put("who", d.who); out.put("kind", "command");
                out.put("command", p.command); out.put("argv", preview(p.argv)); out.put("risk", p.risk); out.put("sim", round(d.sim));
                out.put("agree", d.agree); out.put("streak", streak.getOrDefault(d.pick, 0)); out.put("graduate", GRADUATE);
                if ("never".equals(p.risk)) { out.put("kind", "cant"); out.put("text", "That command is never run by voice."); return out; }
                if (!ready) { pending.put(p.id, p); out.put("auto", false); out.put("needsClick", "confirm".equals(p.risk) && !messageAction(p.argv)); return out; }
                p.auto = true; auto = p; out.put("auto", true);
                out.putAll(execute(auto, auto.command));
                return out;
            }
            record(req, "claude");
        }
        return fromTeacher(text, st, k, new ArrayList<>(), d, req);
    }

    static Map<String, Object> fromTeacher(String text, float[] st, float[] k, List<String> rejected, Decision d, String req) throws IOException {
        final Map<String, Object> t = askTeacher(text, rejected);                    // outside the lock: the CLI can take seconds
        synchronized (LOCK) {
            final String kind = String.valueOf(t.get("kind")), by = String.valueOf(t.getOrDefault("by", "none"));
            final String who = "claude".equals(by) ? "Claude" : "none".equals(by) ? "No teacher" : "Stand-in teacher";
            final Map<String, Object> out = new LinkedHashMap<>();
            out.put("tier", "claude"); out.put("who", who);
            if (t.get("note") != null) out.put("note", t.get("note"));
            final Pending p = new Pending();
            p.text = text; p.st = st; p.k = k; p.who = who; p.rejected = new ArrayList<>(rejected); p.req = req;
            if (d != null) { p.A = d.A; p.L = d.L; }
            final String tn = String.valueOf(t.get("name"));
            if ("command".equals(kind) && cmd(tn) != null && !rejected.contains(tn)) {
                final Map<String, Object> c = cmd(tn);
                p.command = tn;
                final String sl = t.get("slot") == null ? "" : String.valueOf(t.get("slot")).trim();
                p.slot = sl.isEmpty() ? slotFor(c, text) : sl;
                p.argv = resolve(c, p.slot); p.risk = risk(p.argv, String.valueOf(c.get("risk")));
                if ("never".equals(p.risk)) { out.put("kind", "cant"); out.put("text", "That command is never run by voice."); return out; }
                pending.put(p.id, p);
                out.put("id", p.id); out.put("kind", "command"); out.put("command", p.command); out.put("argv", preview(p.argv));
                out.put("risk", p.risk); out.put("needsClick", "confirm".equals(p.risk) && !messageAction(p.argv));
                return out;
            }
            if ("recipe".equals(kind)) {
                final List<String> argv = strs(t.get("argv"));
                String name = clean(String.valueOf(t.getOrDefault("name", "new command")));
                final String r = risk(argv, "safe");
                if (argv.isEmpty() || "never".equals(r)) { out.put("kind", "cant"); out.put("text", "The teacher suggested something vdos never runs by voice: " + display(argv)); return out; }
                if (cmd(name) != null) name = name + " 2";
                final List<String> say = new ArrayList<>(); say.add(text);
                for (String ph : strs(t.get("phrases"))) if (say.size() < 6 && !ph.isBlank()) say.add(ph);
                final Map<String, Object> rc = new LinkedHashMap<>();
                rc.put("name", name); rc.put("argv", argv); rc.put("risk", r); rc.put("say", say); rc.put("by", by);
                // a command with a slot ({text}: a song, a name, a search): the words around the slot are learned from the teacher's example
                // and phrasings, so the slot can be found again in requests no one has taught
                boolean slotted = false; for (String x : argv) if (x.contains("{text}")) slotted = true;
                final String ex = t.get("slot") == null ? "" : String.valueOf(t.get("slot")).trim();
                if (slotted) rc.put("frame", frameWords(text, ex, say.subList(1, say.size())));
                p.recipe = rc; p.command = name;
                p.slot = slotted ? (ex.isEmpty() ? slotFor(rc, text) : ex) : null;
                p.argv = resolve(rc, p.slot); p.risk = risk(p.argv, r);
                if ("never".equals(p.risk)) { out.put("kind", "cant"); out.put("text", "The teacher suggested something vdos never runs by voice: " + display(p.argv)); return out; }
                p.phrases = new ArrayList<>();
                for (String ph : say.subList(1, say.size())) p.phrases.add(ph.replace("{text}", p.slot == null || p.slot.isEmpty() ? "this" : p.slot));
                pending.put(p.id, p);
                out.put("id", p.id); out.put("kind", "recipe"); out.put("command", name); out.put("argv", preview(p.argv)); out.put("risk", p.risk);
                if (p.slot != null) out.put("slot", p.slot);
                out.put("needsClick", true);
                return out;
            }
            out.put("kind", "answer".equals(kind) ? "answer" : "cant");
            out.put("text", String.valueOf(t.getOrDefault("text", "I don't know that one yet.")));
            return out;
        }
    }

    static Map<String, Object> confirm(String id, boolean yes) throws IOException {
        if (gpending.containsKey(id)) return grammarConfirm(id, yes);
        final Pending p;
        final List<String> rej;
        synchronized (LOCK) {
            p = pending.remove(id);
            if (p == null) return Map.<String, Object>of("kind", "cant", "text", "That offer has expired.");
            if (yes) {
                if (p.recipe != null) { book.add(p.recipe); saveBook(); }
                return execute(p, p.command);
            }
            if (p.command != null && p.command.equals(p.A)) { streak.put(p.A, 0); grad.remove(p.A); }
            rej = new ArrayList<>(p.rejected);
            if (p.command != null && !rej.contains(p.command)) rej.add(p.command);
        }
        if (rej.size() >= 3) return Map.<String, Object>of("kind", "cant", "text", "Say it another way, or pick the command on the right.");
        if (p.req != null) record(p.req, "claude");
        final Decision d = new Decision(); d.A = p.A; d.L = p.L;
        return fromTeacher(p.text, p.st, p.k, rej, d, p.req);
    }

    /** after a command ran by itself and the owner said it was wrong */
    static Map<String, Object> wrongAfterRun(String id) throws IOException {
        final Pending p;
        synchronized (LOCK) {
            p = pending.remove(id);
            if (p == null) return Map.<String, Object>of("kind", "cant", "text", "That one is too old to undo.");
            if (p.A != null && p.A.equals(p.command)) { streak.put(p.A, 0); grad.remove(p.A); final int[] v = trustA.get(p.A); if (v != null && v[1] > 0) v[1]--; }
            if (p.L != null && p.L.equals(p.command)) { final int[] v = trustL.get(p.L); if (v != null && v[1] > 0) v[1]--; }
        }
        if (p.req != null) record(p.req, "claude");
        final Decision d = new Decision(); d.A = p.A; d.L = p.L;
        return fromTeacher(p.text, p.st, p.k, new ArrayList<>(List.of(p.command)), d, p.req);
    }

    /** the owner picked the command themselves: a lesson */
    static Map<String, Object> teach(String text, String command) throws IOException {
        final Map<String, Object> c = cmd(command);
        if (c == null) return Map.<String, Object>of("kind", "cant", "text", "No such command.");
        final float[] st = strand(embed(text));
        synchronized (LOCK) { eyes.learn(st, eyes.know(st), command); }
        saveSoon();
        return Map.<String, Object>of("kind", "taught", "command", command, "stage", stage(command));
    }

    /** run (outside the lock), then learn: the strand becomes a lesson for the command that ran, and both sides' offers are scored */
    static Map<String, Object> execute(Pending p, String truth) throws IOException {
        final Map<String, Object> c = cmd(truth);
        final int lines = c != null && c.get("lines") instanceof Double ? ((Double) c.get("lines")).intValue() : 40;
        final Map<String, Object> out = new LinkedHashMap<>(run(p.argv, lines));
        event("ran " + truth + (p.argv.isEmpty() || !p.argv.get(0).startsWith("vdos:") ? ": " + String.valueOf(out.get("output")).split("\n")[0] : ": exit " + out.get("exit")));
        if (out.get("exit") instanceof Number && ((Number) out.get("exit")).intValue() != 0) { out.put("learned", "nothing (it failed)"); return out; }
        synchronized (LOCK) {
            // the teacher named the slot in this request: the words around it join the command's frame
            if (c != null && p.slot != null && c.get("frame") != null && p.who != null && (p.who.contains("Claude") || p.who.contains("Stand-in"))) {
                final List<String> fr = new ArrayList<>(strs(c.get("frame"))); boolean grew = false;
                for (String w : frameWords(p.text, p.slot, List.of())) if (!fr.contains(w)) { fr.add(w); grew = true; }
                if (grew) { c.put("frame", fr); saveBook(); }
            }
            eyes.learn(p.st, p.k, truth);
            for (String ph : p.phrases) { final float[] s2 = strand(embed(ph)); eyes.learn(s2, eyes.know(s2), truth); }
            if (p.A != null) {
                final int[] v = trustA.computeIfAbsent(p.A, x -> new int[2]); v[0]++;
                if (p.A.equals(truth)) { v[1]++; if (streak.merge(p.A, 1, Integer::sum) >= GRADUATE) grad.add(p.A); }
                else { streak.put(p.A, 0); grad.remove(p.A); }
            }
            if (p.L != null) { final int[] v = trustL.computeIfAbsent(p.L, x -> new int[2]); v[0]++; if (p.L.equals(truth)) v[1]++; }
            if (p.auto) pending.put(p.id, p);                                              // kept so "wrong" can take the credit back
            out.put("id", p.id); out.put("learned", truth); out.put("stage", stage(truth)); out.put("ran", display(p.argv));
            out.put("streak", streak.getOrDefault(truth, 0)); out.put("graduate", GRADUATE);
        }
        saveSoon();
        return out;
    }

    static String stage(String n) {
        if (grad.contains(n)) return "allnet";
        final int o = eyes.names.indexOf(n);
        return o >= 0 && eyes.seen.get(o) > 0 ? "modell" : "claude";
    }

    // ---- first start: teach the book's phrasings, measure how well new phrasings are named, choose tau -------------------------------
    static void seed() throws IOException {
        final long t0 = System.nanoTime();
        int maxSay = 0; for (Map<String, Object> c : book) maxSay = Math.max(maxSay, strs(c.get("say")).size());
        final List<Double> own = new ArrayList<>(), unk = new ArrayList<>(); int right = 0, asked = 0;
        for (int r = 0; r < maxSay; r++) for (Map<String, Object> c : book) {
            final List<String> say = strs(c.get("say")); if (r >= say.size()) continue;
            final String name = (String) c.get("name"); final float[] st = strand(embed(say.get(r))); final float[] k = eyes.know(st);
            if (r >= 1) { final Decision d = decide(st, k); asked++; if (name.equals(d.pick)) right++; own.add(eyes.sim(k, eyes.names.indexOf(name))); }
            eyes.learn(st, k, name);
        }
        for (String q : PROBES) { final float[] st = strand(embed(q)); unk.add(decide(st, eyes.know(st)).sim); }
        final List<Double> all = new ArrayList<>(own); all.addAll(unk); all.sort(null);
        double best = -1;
        for (double t : all) {
            int a = 0, b = 0; for (double x : own) if (x >= t) a++; for (double x : unk) if (x < t) b++;
            final double score = (double) a / Math.max(1, own.size()) + (double) b / Math.max(1, unk.size());
            if (score > best) { best = score; TAU = t; }
        }
        int a = 0, b = 0; for (double x : own) if (x >= TAU) a++; for (double x : unk) if (x < TAU) b++;
        seedCheck = String.format("new phrasings named right before being taught: %d of %d", right, asked);
        tauNote = String.format("tau %.3f keeps %d of %d new phrasings of known commands and sends %d of %d unrelated requests to the teacher", TAU, a, own.size(), b, unk.size());
        System.out.println("seeded " + eyes.names.size() + " commands in " + (System.nanoTime() - t0) / 1_000_000 + " ms; " + seedCheck + "; " + tauNote);
    }

    // ---- grammar: clauses, verbs learned by Model L and the All Nets, one argument grammar for every sentence -------------------------
    // A request is split into clauses at "and"/"then"/"," when an action word follows. Each clause is read by its own brain (Model L
    // knowledge + All Nets, the eyes engine) whose names are building blocks, not whole tasks: meet, copy, send, play, and "cmd:<name>"
    // for every plain command in the book. Arguments come from one grammar for all: the people follow the last "to"/"with" (or come
    // right after tell/message/text), the message sits between the verb and "to", and "it/that/the link" is what the step before made.
    // So a new sentence is a new combination of known parts; Claude teaches only a clause no part fits.
    static Eyes gram;
    static final Map<String, int[]> gTrustA = new HashMap<>(), gTrustL = new HashMap<>();
    static final Set<String> VERBS = new java.util.TreeSet<>(List.of("create", "make", "start", "set", "generate", "open", "send", "tell", "message",
        "text", "whatsapp", "share", "forward", "copy", "play", "put", "listen", "search", "google", "look", "show", "list", "check", "run", "lock", "save", "ping",
        "call", "ring", "phone", "dial", "video", "voice"));
    static final Set<String> REFWORDS = Set.of("it", "that", "this", "link", "meeting link", "meet link", "meeting", "meet", "song", "them", "the result", "result");
    static final String[][] SEEDS = {
        {"meet", "create a google meet", "make a meet", "start a new meeting", "set up a video call", "generate a meet link", "create a meeting link", "open a google meet", "new google meet"},
        {"copy", "copy the link", "copy it", "copy that", "copy the meeting link"},
        {"send", "send hi to ravi", "send it to rohan", "send the link to priya", "tell ravi i am late", "message priya see you soon", "whatsapp rohan good morning",
                 "text ravi call me", "share it with karthik", "send to rohan in whatsapp", "send good night to sita"},
        {"play", "play kesariya", "play shape of you on spotify", "put on believer", "play some music", "play a song by arijit singh", "listen to naatu naatu"},
        {"call", "call ravi", "call rohan on whatsapp", "give priya a call", "make a whatsapp call to karthik", "ring sita", "phone ravi", "video call rohan",
                 "voice call priya", "whatsapp call karthik", "can you call ravi", "dial rohan", "call my friend sita now", "start a call with priya"}};
    // example sentences added after a grammar was first made: each is learned once, then listed in grammar-seeds.json
    static final String[][] SEEDS_ADDED = {
        {"send", "tell ravi i will call you later", "text priya call me back", "message rohan call me when you are free", "send call me to karthik",
                 "whatsapp sita please call me", "tell priya to call me", "text karthik i missed your call"}};
    static final Map<String, Pending2> gpending = new ConcurrentHashMap<>();
    // memory (the owner's Live Vector Space idea): every lesson's sentence numbers, recalled exactly when a clause was seen almost word for word
    static final List<String> memPrim = new ArrayList<>(); static final List<float[]> memVec = new ArrayList<>();
    static final double RECALL = 0.86;
    static float[] unit(double[] v) { double n = 1e-12; for (double x : v) n += x * x; n = Math.sqrt(n); final float[] u = new float[v.length]; for (int i = 0; i < v.length; i++) u[i] = (float) (v[i] / n); return u; }
    static void memAdd(double[] v, String prim) { synchronized (memVec) { memPrim.add(prim); memVec.add(unit(v)); } }
    /** {building block, cosine} of the closest lesson */
    static Object[] memNearest(double[] v) {
        final float[] u = unit(v); double best = -1; String bp = null;
        synchronized (memVec) { for (int j = 0; j < memVec.size(); j++) { final float[] m = memVec.get(j); if (m.length != u.length) continue; double d = 0; for (int i = 0; i < u.length; i++) d += u[i] * m[i]; if (d > best) { best = d; bp = memPrim.get(j); } } }
        return new Object[]{bp, best};
    }
    static final class Step { String prim, clause, people = "", content = "", who = "Model L", A, L; boolean ref; float[] st, k; double[] v; double sim; List<Map<String, Object>> cands; String preOut, preProduced; List<Map<String, Object>> choices; boolean locked, all;
        String pickText, prodPhrase, preFail; List<String> prodNames, alts; boolean decoded; }
    static final class Pending2 { final String id = Long.toHexString(new SecureRandom().nextLong()); final long at = System.currentTimeMillis(); String text, req; List<Step> plan = new ArrayList<>(); }

    static void gramInit() throws IOException {
        final Path gb = STATE.resolve("grammar.bin"), gj = STATE.resolve("grammar.json");
        final Path sf = STATE.resolve("grammar-seeds.json"); final Set<String> added = new java.util.TreeSet<>();
        if (Files.exists(gb) && Files.exists(gj)) {
            gram = Eyes.load(gb.toFile(), ml); loadGram(gj);
            try { if (Files.exists(sf)) added.addAll(strs(((Map<?, ?>) parse(Files.readString(sf))).get("added"))); } catch (Exception e) { /* start the list again */ }
            boolean changed = false;
            for (String[] sd : SEEDS) if (!gram.names.contains(sd[0])) {            // a building block added since: learn its seeds once
                for (int i = 1; i < sd.length; i++) gLearn(sd[i], sd[0]);
                changed = true; System.out.println("grammar: added the building block " + sd[0]);
            }
            for (String[] sd : SEEDS_ADDED) for (int i = 1; i < sd.length; i++) if (added.add(sd[i])) { gLearn(sd[i], sd[0]); changed = true; }
            if (changed) { saveGram(); Files.writeString(sf, json(Map.of("added", new ArrayList<>(added)))); }
            System.out.println("grammar: " + gram.names.size() + " building blocks"); return;
        }
        final long t0 = System.nanoTime();
        gram = new Eyes(ml);
        for (String[] sd : SEEDS) for (int i = 1; i < sd.length; i++) gLearn(sd[i], sd[0]);
        for (String[] sd : SEEDS_ADDED) for (int i = 1; i < sd.length; i++) { gLearn(sd[i], sd[0]); added.add(sd[i]); }
        for (Map<String, Object> c : book) { final String pr = primOf(c); if (pr == null) continue; for (String ph : strs(c.get("say"))) gLearn(ph.replace("{text}", "something"), pr); }
        saveGram(); Files.writeString(sf, json(Map.of("added", new ArrayList<>(added))));
        System.out.println("grammar: seeded " + gram.names.size() + " building blocks in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
    }
    /** which building block a book command is (null: a whole task made of blocks, left to the grammar) */
    static String primOf(Map<String, Object> c) {
        final List<String> a = strs(c.get("argv")); if (a.isEmpty()) return null;
        switch (a.get(0)) {
            case "vdos:spotify-play": return "play";
            case "vdos:whatsapp-message": return "send";
            case "vdos:whatsapp-call": return "call";
            case "vdos:meet-new": return "meet";
            case "vdos:meet-share": case "vdos:whatsapp": case "vdos:whatsapp-next": case "vdos:save-contact": return null;
            default: return "cmd:" + c.get("name");
        }
    }
    static void gLearn(String clause, String prim) throws IOException { final double[] v = embed(clause); final float[] st = strand(v); synchronized (LOCK) { gram.learn(st, gram.know(st), prim); } memAdd(v, prim); addVerb(clause); }
    static void addVerb(String clause) { final String[] w = clause.trim().toLowerCase().split("\\s+"); if (w.length > 0 && w[0].matches("[a-z]{2,}") && !FILLER.contains(w[0])) VERBS.add(w[0]); }

    static List<String> clauses(String text) {
        final List<String> out = new ArrayList<>(); final String t = text.trim();
        final java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)\\s*,?\\s*\\b(?:and then|then|and|after that|also)\\b\\s*|\\s*,\\s*").matcher(t);
        int start = 0;
        while (m.find()) {
            final String rest = t.substring(m.end()).trim(); if (rest.isEmpty()) continue;
            final String next = rest.split("\\s+")[0].toLowerCase().replaceAll("[^a-z]", "");
            if (VERBS.contains(next)) { out.add(t.substring(start, m.start()).trim()); start = m.end(); }
        }
        out.add(t.substring(start).trim()); out.removeIf(String::isEmpty);
        return out;
    }
    static Step classify(String clause) throws IOException {
        final Step s = new Step(); s.clause = clause; s.v = embed(clause); s.st = strand(s.v);
        synchronized (LOCK) {
            s.k = gram.know(s.st);
            final Eyes.Answer ans = gram.identify(s.st, s.k);
            s.A = gram.names.get(argmax(ans.genes)); s.L = gram.names.get(argmax(ans.model));
            final boolean useA = !s.A.equals(s.L) && trust(gTrustA, s.A) > trust(gTrustL, s.L);
            s.prim = useA ? s.A : s.L; s.who = useA ? "All Net" : "Model L";
            s.sim = gram.sim(s.k, gram.names.indexOf(s.prim));
        }
        if (s.prim.startsWith("cmd:") && cmd(s.prim.substring(4)) == null) s.sim = -1;      // its command is gone: ask instead
        if (s.prim.startsWith("mac:") && !macInv().containsKey(s.prim.substring(4))) s.sim = -1; // its function left mac.py: ask instead
        final Object[] mem = memNearest(s.v);                            // seen almost word for word before: the memory recalls it exactly
        if (mem[0] != null && (Double) mem[1] >= RECALL && gram.names.contains((String) mem[0])) { s.prim = (String) mem[0]; s.who = "Memory"; s.sim = Math.max(s.sim, TAU); }
        if (isQuestion(clause) && ACTION_BLOCKS.contains(s.prim)) s.sim = Math.min(s.sim, TAU - 1e-6);   // grammar: a question is never an order to play/send/call/meet
        final String head = headAction(clause);                           // grammar: the head verb decides call vs send
        if (head != null && gram.names.contains(head) && !head.equals(s.prim) && (head.equals("call") || ACTION_BLOCKS.contains(s.prim) || s.prim.startsWith("mac:") || head.equals("copy") && s.prim.startsWith("cmd:") || head.equals("send") && s.prim.startsWith("cmd:") && knownName(parseSend(clause)[1]))) {
            s.prim = head; s.who = "Grammar"; s.sim = Math.max(s.sim, TAU);
        }
        if (head != null && head.equals(s.prim)) { s.locked = true; s.sim = Math.max(s.sim, TAU); }   // "send ..." / "call ...": the verb decides, however unsure the nets were; the map does not take it over
        final String plain = clause.trim().replaceFirst("(?i)^(?:can you |could you |will you |would you |please |pls |hey vdos,? |vdos,? )+", "");
        final java.util.regex.Matcher fh = FIND_HEAD.matcher(plain);
        if (fh.find() && FILE_OBJECT.matcher(plain).find() && macInv().containsKey("find_file")) {
            s.prim = "mac:find_file"; s.who = "Grammar"; s.sim = Math.max(s.sim, TAU);
            s.content = json(Map.of("memory", plain.substring(fh.end()).replaceAll("[?!.]+$", "").trim()));
            return s;
        }
        args(s);
        return s;
    }
    static final java.util.regex.Pattern FIND_HEAD = java.util.regex.Pattern.compile("(?i)^(?:find|look for|locate|where is|where's|wheres|search for|search my mac for|search)\\s+(?!the web|google|online|the internet|youtube|spotify)");
    static final java.util.regex.Pattern SEND_HEAD = java.util.regex.Pattern.compile("(?i)^(?:send|text|message|msg|write|ping|share|forward|ask|remind|let)\\b|^tell\\b(?!\\s+me\\b)"
        + "|^say\\b(?!.*\\b(?:out loud|aloud|loudly)\\b)(?=.*\\s(?:to|with)\\s)|^whatsapp\\b(?!\\s+(?:video\\s+|voice\\s+)?call)");
    static final java.util.regex.Pattern COPY_HEAD = java.util.regex.Pattern.compile("(?i)^copy\\b(?!\\s+(?:the\\s+|this\\s+|that\\s+|my\\s+)?(?:file|files|folder|document|photo|photos)\\b)");
    static final java.util.regex.Pattern CALL_HEAD = java.util.regex.Pattern.compile("(?i)^(?:(?:whatsapp|voice|video|audio)\\s+)?(?:call|ring|phone|dial)(?:\\s+up)?\\s+(?!me\\b)\\S"
        + "|^give\\s+(?!a\\s)(?:\\S+\\s+){1,3}?a\\s+(?:whatsapp\\s+|voice\\s+|video\\s+)?(?:call|ring)\\b|^give\\s+a\\s+(?:whatsapp\\s+|voice\\s+|video\\s+)?(?:call|ring)\\s+to\\s+\\S"
        + "|^(?:make|place|start|do|have)\\s+(?:a\\s+)?(?:whatsapp\\s+|voice\\s+|video\\s+|audio\\s+)*call\\s+(?:to|with)\\s+\\S");
    static final java.util.regex.Pattern CALL_TAIL = java.util.regex.Pattern.compile("(?i)\\b(?:call|phone)\\s+(?:karo|kar\\s+do|kardo|lagao|laga\\s+do|cheyyi|chey|cheyandi|chesi)\\b");
    static final Set<String> ACTION_BLOCKS = Set.of("play", "send", "call", "meet", "copy");
    static final java.util.regex.Pattern QUESTION = java.util.regex.Pattern.compile("(?i)^(?:is|are|was|were|what|what's|whats|which|who|whose|how|does|did|why|when|where|has|have|am i)\\b");
    /** a question ("is spotify playing", "what song is on"), after "can you", "please"...: never one of the action blocks */
    static boolean isQuestion(String clause) {
        final String c = clause.trim().replaceFirst("(?i)^(?:can you |could you |will you |would you |please |pls |hey vdos,? |vdos,? )+", "");
        return QUESTION.matcher(c).find() || c.endsWith("?");
    }
    /** "call" or "send" when the clause's head verb is one of theirs (after "can you", "please"...), else null: the nets decide */
    static String headAction(String clause) {
        final String c = clause.trim().replaceFirst("(?i)^(?:can you |could you |will you |would you |please |pls |hey vdos,? |vdos,? )+", "");
        if (SEND_HEAD.matcher(c).find()) return "send";
        if (CALL_HEAD.matcher(c).find() || CALL_TAIL.matcher(c).find()) return "call";
        if (COPY_HEAD.matcher(c).find()) return "copy";
        return null;
    }
    static void args(Step s) {
        s.people = ""; s.content = ""; s.ref = false;
        if (s.prim.equals("send")) {
            final String[] pm = parseSend(s.clause); s.content = pm[0]; s.people = pm[1];
            final String c = pm[0].toLowerCase().replaceAll("^(?:the|a|an|my|this|that)\\s+", "").replaceAll("\\s+(?:link|too|also)$", " link").trim();
            s.ref = pm[0].isEmpty() || REFWORDS.contains(pm[0].toLowerCase().trim()) || REFWORDS.contains(c) || c.endsWith(" link");
        } else if (s.prim.equals("call")) {
            final String[] pc = parseCall(s.clause); s.people = pc[0]; s.content = pc[1];
        } else if (s.prim.startsWith("mac:")) {
            s.content = macArgs(s.prim.substring(4), s.clause);
        } else if (s.prim.equals("copy")) {
            final java.util.regex.Matcher cm = java.util.regex.Pattern.compile("(?i)^(?:can you |could you |please |pls )?(?:copy|clip)\\b\\s*(.*)$").matcher(s.clause.trim());
            final String obj = cm.find() ? cm.group(1).replaceAll("(?i)\\s+(?:to|into|onto|on)\\s+(?:the\\s+|my\\s+)?clipboard\\b", "").replaceAll("[?!.]+$", "").trim() : "";
            final String c = obj.toLowerCase().replaceAll("^(?:the|a|an|my|this|that)\\s+", "").trim();
            s.content = obj; s.ref = obj.isEmpty() || REFWORDS.contains(obj.toLowerCase()) || REFWORDS.contains(c) || c.equals("link") || c.endsWith(" link");
        } else if (s.prim.equals("play")) {
            s.content = s.clause.replaceFirst("(?i)^\\s*(?:please |can you )?(?:play|put on|listen to|start playing)\\s+", "").replaceAll("(?i)\\s+(?:on|in)\\s+spotify\\b", "").trim();
        }
    }
    /** {message, people}: "send hi to manavmenon", "send to rohan in whatsapp" (message: what came before), "tell ravi i am late" */
    static String[] parseSend(String clause) {
        String s = " " + clause.trim().replaceAll("(?i)\\s+(?:on|in|via|through|over)\\s+whatsapp\\b", "").replaceAll("[?!.]+$", "") + " ";
        s = s.replaceFirst("(?i)^\\s*(?:can you |could you |please |pls )?(?:send|say|text|message|whatsapp|tell|write|ping|share|forward|ask|remind|let)\\s+", " ");
        final String lo = s.toLowerCase();
        if (clause.trim().toLowerCase().matches("^(?:can you |could you |please )?(?:tell|ask|remind|let|message|text|whatsapp|ping|send(?!.*\\s(?:to|with)\\s))\\s+.*")) {      // the person comes right after these verbs
            final String[] w = s.trim().split("\\s+");
            @SuppressWarnings("unchecked") final Map<String, Object> people = (Map<String, Object>) contactsFile().getOrDefault("people", new LinkedHashMap<>());
            @SuppressWarnings("unchecked") final Map<String, Object> groups = (Map<String, Object>) contactsFile().getOrDefault("groups", new LinkedHashMap<>());
            final int skip = w.length > 2 && w[0].matches("(?i)the|my") ? 1 : 0;
            final Set<String> known = new HashSet<>();                             // names and groups, any case
            for (String k : people.keySet()) known.add(k.toLowerCase()); for (String k : groups.keySet()) known.add(k.toLowerCase());
            for (int n = Math.min(3, w.length - skip - 1); n >= 1; n--) {          // the longest known name: "meera rao", then "meera"
                final String name = String.join(" ", Arrays.copyOfRange(w, skip, skip + n)).toLowerCase();
                if (known.contains(name))
                    return new String[]{String.join(" ", Arrays.copyOfRange(w, skip + n, w.length)).replaceFirst("(?i)^to\\s+", "").replaceFirst("(?i)^know\\s+(?:that\\s+)?", ""), name};
            }
        }
        final int cut = Math.max(lo.lastIndexOf(" to "), lo.lastIndexOf(" with "));
        if (cut >= 0) return new String[]{s.substring(0, cut).trim(), s.substring(lo.indexOf(' ', cut + 1)).trim()};
        final String[] w = s.trim().split("\\s+");
        return w.length == 0 ? new String[]{"", ""} : new String[]{String.join(" ", Arrays.copyOfRange(w, 1, w.length)), w[0]};
    }
    /** {person, voice|video}: "call manav menon", "give nila a call", "make a whatsapp call to rohan", "video call priya on whatsapp" */
    static String[] parseCall(String clause) {
        String s = " " + clause.trim().replaceAll("[?!.]+$", "") + " ";
        final String kind = s.toLowerCase().matches(".*\\bvideo\\b.*") ? "video" : "voice";
        s = s.replaceAll("(?i)\\s+(?:on|in|via|through|over|using)\\s+whatsapp\\b", " ").replaceAll("(?i)\\b(?:right now|now|please|pls|quickly|for me|back)\\b", " ");
        s = " " + s.trim().replaceFirst("(?i)^(?:can you |could you |will you |hey vdos |vdos )+", "") + " ";
        final java.util.regex.Matcher g = java.util.regex.Pattern.compile("(?i)^\\s*give\\s+(?:a\\s+(?:whatsapp\\s+|voice\\s+|video\\s+)?call\\s+to\\s+(.+?)|(.+?)\\s+a\\s+(?:whatsapp\\s+|voice\\s+|video\\s+)?(?:call|ring))\\s*$").matcher(s);
        if (g.find()) return new String[]{(g.group(1) != null ? g.group(1) : g.group(2)).trim(), kind};
        final java.util.regex.Matcher h = java.util.regex.Pattern.compile("(?i)^\\s*(.+?)\\s+(?:ko\\s+|ki\\s+|ku\\s+|ni\\s+|nu\\s+)?(?:whatsapp\\s+|video\\s+)?(?:call|phone)\\s+(?:karo|kar\\s+do|kardo|lagao|laga\\s+do|cheyyi|chey|cheyandi|chesi)\\b").matcher(s);
        if (h.find()) return new String[]{h.group(1).trim(), kind};
        s = s.replaceFirst("(?i)^\\s*(?:make|place|start|do|have)\\s+(?:a\\s+)?(?:whatsapp\\s+|voice\\s+|video\\s+|audio\\s+)*call\\s+(?:to|with)\\s+", " ");
        s = s.replaceFirst("(?i)^\\s*(?:whatsapp\\s+|voice\\s+|video\\s+|audio\\s+)*(?:call|ring|phone|dial)(?:\\s+up)?\\s+(?:to\\s+)?", " ");
        return new String[]{s.trim().replaceAll("\\s+", " "), kind};
    }
    // ---- files: the object of "send" can be a file ("send the zebra report to kabir"): grammar, like the head verb and questions
    static final java.util.regex.Pattern FILE_OBJECT = java.util.regex.Pattern.compile("(?i)\\b(?:file|files|document|doc|docs|pdf|photo|photos|picture|pictures|pic|pics|image|images|video|videos|screenshot|presentation|slides|deck|spreadsheet|sheet|excel|resume|cv|zip|report|recording)\\b|\\b\\w+\\.(?:pdf|jpe?g|png|heic|docx?|xlsx?|pptx?|key|numbers|pages|mov|mp4|zip|txt|csv)\\b");
    static final java.util.regex.Pattern ORDINAL = java.util.regex.Pattern.compile("(?i)^(?:the |number |no\\.? )?(\\d|one|two|three|four|five|first|second|third|fourth|fifth|1st|2nd|3rd|4th|5th)(?: one| file)?[.!]?$");
    static volatile String lastProduced; static volatile long lastProducedAt;
    static String lastProduced() { return System.currentTimeMillis() - lastProducedAt < 10 * 60_000L ? lastProduced : null; }
    /** a file path in a step's result: the first line of find_file's list ("1. /path (when, size)"), or a path on its own */
    static String fileOf(String v) {
        if (v == null) return null;
        final java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?m)^(?:1\\. )?(/[^\\n]*?)(?: \\([^\\n()]*\\))?$").matcher(v.strip());
        return m.find() && Files.isRegularFile(Paths.get(m.group(1))) ? m.group(1) : null;
    }
    static String nthFile(String list, int n) {
        final java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?m)^" + n + "\\. (/[^\\n]*?) \\([^\\n()]*\\)$").matcher(list == null ? "" : list);
        return m.find() && Files.isRegularFile(Paths.get(m.group(1))) ? m.group(1) : null;
    }
    static int ordinal(String t) {
        final java.util.regex.Matcher m = ORDINAL.matcher(t.trim()); if (!m.find()) return 0;
        final String w = m.group(1).toLowerCase();
        return switch (w) { case "1", "one", "first", "1st" -> 1; case "2", "two", "second", "2nd" -> 2; case "3", "three", "third", "3rd" -> 3; case "4", "four", "fourth", "4th" -> 4; case "5", "five", "fifth", "5th" -> 5; default -> 0; };
    }
    static final ThreadLocal<String> CONTEXT = ThreadLocal.withInitial(() -> "");   // "finder": said through the badge beside a Finder selection
    static final ThreadLocal<List<String>> CONTEXT_FILES = ThreadLocal.withInitial(ArrayList::new);   // the files right-clicked in Finder
    static final java.util.regex.Pattern SELECTED = java.util.regex.Pattern.compile("(?i)^(?:this|this file|this one|that file|these|these files|those|those files|them|all of them|the selected files?|selected files?|what i selected|the files? i selected|the files? i picked|the selection)$");
    static void expandFileSends(Pending2 g) {
        for (int i = 0; i < g.plan.size(); i++) {
            final Step s = g.plan.get(i);
            final boolean badge = "finder".equals(CONTEXT.get());
            final String object = (" " + s.clause.trim()).replaceFirst("(?i)^\\s*(?:can you |please |pls )?(?:send|share|forward|whatsapp|whats app)\\b\\s*", "")
                    .replaceFirst("(?i)(?:^|\\s+)(?:to|with)\\s+.*$", "").replaceFirst("(?i)\\s+(?:on|in|via|through)\\s+whats ?app\\b", "").replaceAll("[?!.]+$", "").trim();
            if (i == 0 && s.prim.equals("send") && (SELECTED.matcher(object).find() || badge && object.isEmpty()) && (badge || fileOf(lastProduced()) == null)) {
                final Step f = new Step(); f.prim = "mac:finder_selected_files"; f.clause = "what is selected in Finder"; f.who = "Grammar"; f.sim = TAU;
                f.content = "{}"; fileChoices(f);
                if (f.choices != null && !f.choices.isEmpty()) {                 // something is selected: that is "this"
                    f.all = s.clause.toLowerCase().matches(".*\\b(?:these|those|them|all|files)\\b.*") && f.choices.size() > 1;
                    if (f.choices.size() == 1 || f.all) f.preProduced = String.valueOf(f.choices.get(0).get("path"));
                    g.plan.add(0, f); s.ref = true; i++; continue;
                }
            }
            if (!s.prim.equals("send") || s.ref || s.content == null) continue;
            final int n = ordinal(s.content.replaceAll("(?i)\\s+file$", ""));
            final String last = lastProduced();
            if (n > 0 && last != null && nthFile(last, n) != null) {           // "send the second one to kabir", after a search
                final Step f = new Step(); f.prim = "mac:find_file"; f.clause = "the last search"; f.who = "Grammar"; f.sim = TAU;
                f.content = json(Map.of("memory", "the last search")); f.preOut = last; f.preProduced = nthFile(last, n);
                g.plan.add(i, f); s.ref = true; i++; continue;
            }
            if (!FILE_OBJECT.matcher(s.content).find() || !SEND_HEAD.matcher(s.clause.trim().replaceFirst("(?i)^(?:can you |could you |please |pls )+", "")).find()) continue;
            final Step f = new Step(); f.prim = "mac:find_file"; f.clause = "find " + s.content; f.who = "Grammar"; f.sim = TAU;
            f.content = json(Map.of("memory", s.content));
            g.plan.add(i, f); s.ref = true; i++;
        }
    }
    static final double W_FILE_ML = 0.35;                                 // Model L orders files that match about equally; an exact name stays first
    @SuppressWarnings("unchecked")
    static String memoryOf(String content) { try { return String.valueOf(((Map<String, Object>) parse(content)).get("memory")); } catch (Exception e) { return ""; } }
    static String speakable(String name) { return name.replaceAll("\\.[A-Za-z0-9]{1,5}$", "").replaceAll("[_\\-]+", " ").replaceAll("\\s+", " ").trim(); }
    static String lastFolder(String folder) { final String f = folder.replaceAll("/+$", ""); return f.substring(f.lastIndexOf('/') + 1); }
    /** what was said against each candidate's name and folder, read by Model L; with the finder's own score; the best five are the choices */
    @SuppressWarnings("unchecked")
    static void fileChoices(Step s) {
        final boolean selection = s.prim.equals("mac:finder_selected_files");
        final Map<String, String> env = new HashMap<>(Map.of("VDOS_FIND_JSON", "1"));
        if (selection && !CONTEXT_FILES.get().isEmpty()) env.put("VDOS_FAKE_SELECTION", String.join("|", CONTEXT_FILES.get()));   // the files given
        final Map<String, Object> r = macRun(s.prim.substring(4), selection ? "{}" : s.content, env);
        List<Object> rows;
        try { rows = (List<Object>) parse(String.valueOf(r.get("output"))); } catch (Exception e) { rows = new ArrayList<>(); }
        final String memory = memoryOf(s.content);
        s.choices = new ArrayList<>();
        if (rows.isEmpty()) { s.preOut = selection ? "Nothing is selected in Finder." : "Nothing close to \u201c" + memory + "\u201d."; s.preProduced = null; return; }
        float[] kq = null;
        if (!selection) try { final float[] st = strand(embed(memory)); synchronized (LOCK) { kq = gram.know(st); } } catch (IOException e) { /* the finder's order then */ }
        final List<Map<String, Object>> cs = new ArrayList<>();
        for (Object o : rows) {
            final Map<String, Object> f = new LinkedHashMap<>((Map<String, Object>) o);
            double ml = 0;
            if (kq != null) try {
                final float[] st = strand(embed(speakable(String.valueOf(f.get("name"))) + " in " + lastFolder(String.valueOf(f.get("folder")))));
                final float[] kd; synchronized (LOCK) { kd = gram.know(st); }
                double d = 0; for (int i = 0; i < kd.length && i < kq.length; i++) d += (double) kq[i] * kd[i];
                ml = d / 8;
            } catch (IOException e) { /* this one keeps its finder score */ }
            f.put("ml", ml); f.put("rank", ((Number) f.get("score")).doubleValue() + W_FILE_ML * ml);
            cs.add(f);
        }
        cs.sort((a, b) -> Double.compare((Double) b.get("rank"), (Double) a.get("rank")));
        s.choices = new ArrayList<>(cs.subList(0, Math.min(selection ? 10 : 5, cs.size())));
        final StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.choices.size(); i++) { final Map<String, Object> f = s.choices.get(i);
            b.append(i == 0 ? "" : "\n").append(i + 1).append(". ").append(f.get("path")).append(" (").append(f.get("modified")).append(", ").append(f.get("size")).append(")"); }
        s.preOut = b.toString(); s.preProduced = String.valueOf(s.choices.get(0).get("path"));
        event("files: " + s.choices.size() + " choices, ranked by Model L");
    }
    static String choiceLine(Map<String, Object> f, int n) { return n + ". " + f.get("name") + "  \u00b7  " + shortPath(String.valueOf(f.get("folder"))).replaceFirst("^~/", "") + ", " + f.get("modified"); }
    static String choiceSpoken(Map<String, Object> f, int n) { return n + ", " + speakable(String.valueOf(f.get("name"))) + ", in " + lastFolder(String.valueOf(f.get("folder"))) + ", " + f.get("modified"); }
    static void preRun(Pending2 g) {
        for (Step s : g.plan) if (s.decoded && s.preOut == null) {
            String fail = null;
            for (String name : s.alts) {
                final Map<String, Object> r = macRun(name, "{}");
                final String o = String.valueOf(r.get("output")).trim();
                if (Integer.valueOf(0).equals(r.get("exit")) && usable(name, o)) { s.prim = "mac:" + name; s.preOut = o; s.preProduced = o; break; }
                if (fail == null && !o.toLowerCase().contains("execution error") && !o.equalsIgnoreCase("not running") && !o.isBlank()) fail = o;   // a reading's own words
            }
            if (s.preOut == null) s.preFail = fail != null ? fail : "The Mac could not read that just now";
        }
        for (int i = 0; i < g.plan.size(); i++) {                             // a file search always runs first: the plan lists what it found
            final Step s = g.plan.get(i);
            if ((s.prim.equals("mac:find_file") || s.prim.equals("mac:finder_selected_files")) && s.preOut == null) fileChoices(s);
        }
        for (int i = 0; i + 1 < g.plan.size(); i++) {
            final Step s = g.plan.get(i), next = g.plan.get(i + 1);
            if (!s.prim.startsWith("mac:") || s.preOut != null || !next.ref) continue;
            final Map<String, Object> f = macInv().get(s.prim.substring(4));
            if (f == null || !Boolean.TRUE.equals(f.get("reads"))) continue;
            final Map<String, Object> r = macRun(s.prim.substring(4), s.content);
            if (Integer.valueOf(0).equals(r.get("exit"))) { s.preOut = String.valueOf(r.get("output")); s.preProduced = s.preOut.startsWith("1. /") ? fileOf(s.preOut) : s.preOut; }
        }
    }
    static String shortPath(String p) { final String h = System.getProperty("user.home"); return p.startsWith(h + "/") ? "~" + p.substring(h.length()) : p; }
    static String fileLabel(String p) { final Path x = Paths.get(p); return "\u201c" + x.getFileName() + "\u201d (" + shortPath(String.valueOf(x.getParent())) + ")"; }
    /** "2", "the second one": another file from the list shown in the plan, which is offered again */
    static volatile String lastFilePlan;
    static Map<String, Object> pickFile(String text) throws IOException {
        final int n = ordinal(text.toLowerCase().replaceAll("^(?:send|pick|choose|take)\\s+", "").replaceAll("^number\\s+", "").trim());
        if (n == 0 || lastFilePlan == null || gpending.get(lastFilePlan) == null) return null;
        return pick(lastFilePlan, n);
    }
    /** the app's tap on a choice, or a number said: that file, then the plan runs (the question was which one) */
    static Map<String, Object> pick(String id, int n) throws IOException {
        final Pending2 g = gpending.get(id);
        if (g == null) return Map.<String, Object>of("kind", "cant", "text", "That offer has expired.");
        for (Step s : g.plan) if (s.choices != null && n >= 1 && n <= s.choices.size()) {
            s.preProduced = String.valueOf(s.choices.get(n - 1).get("path"));
            event("files: picked choice " + n);
            return grammarConfirm(id, true);
        }
        return Map.<String, Object>of("kind", "cant", "text", "There is no file " + n + " in that list.");
    }
    static String lastMeet() {
        try {
            @SuppressWarnings("unchecked") final Map<String, Object> m = (Map<String, Object>) parse(Files.readString(STATE.resolve("last-meet.json")));
            return System.currentTimeMillis() / 1000.0 - ((Number) m.get("at")).doubleValue() < 600 ? "Join my Google Meet: " + m.get("link") : null;
        } catch (Exception e) { return null; }
    }
    static String circ(int i) { return i >= 1 && i <= 9 ? String.valueOf((char) (0x2460 + i - 1)) : i + "."; }
    static String describe(Step s, Step before) {
        if (s.prim.equals("mac:finder_selected_files") && s.choices != null && !s.choices.isEmpty()) {
            if (s.choices.size() == 1) return "selected in Finder: " + fileLabel(String.valueOf(s.choices.get(0).get("path")));
            final StringBuilder b = new StringBuilder(s.all ? "all " + s.choices.size() + " files selected in Finder:" : s.choices.size() + " files are selected in Finder:");
            for (int i = 0; i < s.choices.size(); i++) b.append("\n      ").append(choiceLine(s.choices.get(i), i + 1));
            return b.toString();
        }
        if (s.choices != null && s.choices.size() > 1) {
            final StringBuilder b = new StringBuilder("files like \u201c" + memoryOf(s.content) + "\u201d, best first (Model L):");
            for (int i = 0; i < s.choices.size(); i++) b.append("\n      ").append(choiceLine(s.choices.get(i), i + 1));
            return b.toString();
        }
        if (s.prim.startsWith("mac:") && s.preProduced != null && fileOf(s.preProduced) != null) return "found " + fileLabel(s.preProduced);
        if (s.prim.startsWith("mac:") && s.preOut != null && s.preOut.startsWith("Nothing close")) return s.preOut;
        if (s.prim.equals("send") && s.ref && before != null && before.all)
            return "WhatsApp " + peopleOf(s.people) + ": all " + before.choices.size() + " files, one after another";
        if (s.prim.equals("send") && s.ref && before != null && before.choices != null && before.choices.size() > 1)
            return "WhatsApp " + peopleOf(s.people) + ": the one you pick (say or tap its number; yes = 1)";
        if (s.prim.equals("send") && s.ref && before != null && before.preProduced != null && fileOf(before.preProduced) != null)
            return "WhatsApp " + peopleOf(s.people) + ": the file \u201c" + Paths.get(before.preProduced).getFileName() + "\u201d";
        if (s.prim.equals("send") && s.ref && before == null && fileOf(lastProduced()) != null)
            return "WhatsApp " + peopleOf(s.people) + ": the file you found, \u201c" + Paths.get(fileOf(lastProduced())).getFileName() + "\u201d";
        if (s.decoded && s.preOut != null) return "Mac: " + s.prim.substring(4) + "() \u2192 \u201c" + shortVal(s.preOut) + "\u201d";
        if (s.prim.equals("send") && s.ref && before != null && before.prim.startsWith("mac:")) {
            if (before.preOut != null && fileOf(before.preProduced) == null) return "WhatsApp " + peopleOf(s.people) + ": \u201c" + shortVal(before.preOut) + "\u201d";
            if (givesFile(before)) return "WhatsApp " + peopleOf(s.people) + ": the file it saves";
        }
        if (s.prim.equals("copy") && s.ref && before != null && before.preOut != null) return "copy \u201c" + shortVal(before.preOut) + "\u201d";
        if (s.prim.equals("copy") && !s.ref && s.content != null && !s.content.isEmpty()) return "copy \u201c" + s.content + "\u201d";
        if (s.prim.startsWith("mac:")) return "Mac: " + s.prim.substring(4) + "(" + macArgText(s.content, "=").replace("\u201c@produced\u201d", producedText(s.content, before, s.prim.substring(4))) + ")";
        switch (s.prim) {
            case "meet": return "new Google Meet";
            case "copy": return "copy " + (before == null ? "it" : before.prim.equals("meet") ? "the link" : "that");
            case "send": return "WhatsApp " + peopleOf(s.people) + ": " + (s.ref ? (before == null ? "the last meeting link" : before.prim.equals("meet") || before.prim.equals("copy") ? "the meeting link"
                : before.prim.equals("play") ? "the song's link" : "the result") : "“" + cap1(s.content) + "”");
            case "play": return "play “" + s.content + "” on Spotify";
            case "call": return "WhatsApp " + ("video".equals(s.content) ? "video call" : "call") + " to " + peopleOf(s.people);
            default: { final Map<String, Object> c = cmd(s.prim.substring(4)); return s.prim.substring(4) + (c == null ? "" : " (" + display(strs(c.get("argv"))) + ")"); }
        }
    }
    /** messages and calls: a spoken yes is enough for these (the owner, 1 Dec 2026: "Spoken yes is fine"); other confirm steps need a click */
    static boolean messageAction(List<String> argv) {
        return !argv.isEmpty() && Set.of("vdos:whatsapp-message", "vdos:whatsapp-call", "vdos:meet-share", "vdos:whatsapp", "vdos:whatsapp-next").contains(argv.get(0));
    }
    /** the plan as vdos asks it out loud: "Call Manav Menon on WhatsApp?", "Make a new Google Meet, then send the meeting link to Rohan on WhatsApp?" */
    static String askText(List<Step> plan) {
        final StringBuilder b = new StringBuilder();
        for (int i = 0; i < plan.size(); i++) {
            final Step s = plan.get(i), before = i == 0 ? null : plan.get(i - 1);
            if (s.preProduced != null && fileOf(s.preProduced) != null && i + 1 < plan.size() && plan.get(i + 1).ref) continue;   // the send says which file
            if (s.decoded && s.preOut != null && i + 1 < plan.size() && plan.get(i + 1).ref) continue;                              // the next step says the value
            if (s.prim.equals("send") && s.ref && before != null && before.prim.startsWith("mac:") && (before.choices == null || before.choices.isEmpty())
                    && (before.preProduced == null || fileOf(before.preProduced) == null)) {
                b.append(b.length() == 0 ? "" : ", then ").append("send ").append(before.preOut != null ? "\u201c" + shortVal(before.preOut) + "\u201d" : "it").append(" to ").append(peopleOf(s.people)).append(" on WhatsApp");
                continue;
            }
            if (s.prim.equals("copy") && (s.ref && before != null && before.preOut != null || !s.ref && s.content != null && !s.content.isEmpty())) {
                b.append(b.length() == 0 ? "" : ", then ").append("copy \u201c").append(s.ref ? shortVal(before.preOut) : s.content).append("\u201d");
                continue;
            }
            final String part;
            switch (s.prim) {
                case "meet": part = "make a new Google Meet"; break;
                case "copy": part = "copy " + (before != null && before.prim.equals("meet") ? "the link" : "it"); break;
                case "send": part = s.ref && before != null && before.all
                    ? "send all " + before.choices.size() + " files selected in Finder to " + peopleOf(s.people) + " on WhatsApp"
                    : s.ref && before != null && before.choices != null && before.choices.size() > 1
                    ? (before.prim.equals("mac:finder_selected_files") ? before.choices.size() + " files are selected in Finder: " : "I found " + before.choices.size() + " files like \u201c" + memoryOf(before.content) + "\u201d: ")
                        + String.join("; ", java.util.stream.IntStream.range(0, before.choices.size()).mapToObj(k -> choiceSpoken(before.choices.get(k), k + 1)).toList())
                        + ". Which one should I send to " + peopleOf(s.people)
                    : s.ref && before != null && before.preProduced != null && fileOf(before.preProduced) != null
                    ? "send \u201c" + Paths.get(before.preProduced).getFileName() + "\u201d from " + shortPath(String.valueOf(Paths.get(before.preProduced).getParent())) + " to " + peopleOf(s.people) + " on WhatsApp"
                    : s.ref && before == null && fileOf(lastProduced()) != null ? "send \u201c" + Paths.get(fileOf(lastProduced())).getFileName() + "\u201d to " + peopleOf(s.people) + " on WhatsApp"
                    : "send " + (s.ref ? (before == null ? "the last meeting link" : before.prim.equals("meet") || before.prim.equals("copy") ? "the meeting link"
                    : before.prim.equals("play") ? "the song" : "the result") : "“" + cap1(s.content) + "”") + " to " + peopleOf(s.people) + " on WhatsApp"; break;
                case "call": part = ("video".equals(s.content) ? "video call " : "call ") + peopleOf(s.people) + " on WhatsApp"; break;
                case "play": part = "play " + s.content + " on Spotify"; break;
                default: part = s.prim.startsWith("mac:") && s.preProduced != null && fileOf(s.preProduced) != null ? "I found " + fileLabel(s.preProduced)
                    : s.prim.startsWith("mac:") ? macAsk(s).replace("\u201c@produced\u201d", producedText(s.content, before, s.prim.substring(4))) : s.prim.startsWith("cmd:") ? s.prim.substring(4) : s.prim;
            }
            b.append(b.length() == 0 ? "" : ", then ").append(part);
        }
        return cap1(b.toString()) + "?";
    }
    static String cap1(String t) { return t.isEmpty() ? t : Character.toUpperCase(t.charAt(0)) + t.substring(1); }
    static String planText(List<Step> plan) {
        final StringBuilder b = new StringBuilder(); boolean sends = false;
        final List<String> parts = new ArrayList<>(); for (int i = 0; i < plan.size(); i++) parts.add(describe(plan.get(i), i == 0 ? null : plan.get(i - 1)));
        final String sep = parts.stream().anyMatch(x -> x.contains("\n")) ? "\n" : "   ";      // a list gets each step on its own line
        for (int i = 0; i < plan.size(); i++) { b.append(i == 0 ? "" : sep).append(plan.size() > 1 ? circ(i + 1) + " " : "").append(parts.get(i)); sends |= plan.get(i).prim.equals("send"); }
        if (sends && autosend()) b.append("   (sends when you say yes)");
        return b.toString();
    }
    static String stepRisk(Step s) {
        if (s.prim.equals("send") || s.prim.equals("call")) return "confirm";
        if (s.prim.startsWith("mac:")) { final Map<String, Object> f = macInv().get(s.prim.substring(4)); return f == null ? "never" : String.valueOf(f.get("risk")); }
        if (!s.prim.startsWith("cmd:")) return "safe";
        final Map<String, Object> c = cmd(s.prim.substring(4)); return c == null ? "never" : risk(resolve(c, slotFor(c, s.clause)), String.valueOf(c.get("risk")));
    }
    // ---- the Mac as one codebase (lab/work-vdos/laptop, the owner's idea): when no building block is close, the 3-D map of mac.py
    // (Live Vector Space words + MiniLM meaning) offers its 5 nearest runnable functions; Model L reads their names and docstrings and picks
    // the closest in its own knowledge; the plan shows it. A run that works teaches the grammar a building block "mac:<function>" with
    // its own All Nets, so next time the nets pick it without the map. Claude still teaches when the pick was wrong ("Not that").
    static String MAP = "http://127.0.0.1:8987", FILES_ONLY;
    static final double W_MEANING = 1.0;                                    // the map's meaning score as context for Model L's pick (40-request set: 31 -> 34)
    static volatile Map<String, Map<String, Object>> macInv; static volatile long macInvAt;
    static Path macDir() { return root.resolve("lab/work-vdos/laptop"); }
    @SuppressWarnings("unchecked")
    static Map<String, Map<String, Object>> macInv() {
        final Path f = macDir().resolve("inventory.json");
        try {
            final long m = Files.getLastModifiedTime(f).toMillis();
            if (macInv == null || m != macInvAt) {
                final Map<String, Map<String, Object>> x = new HashMap<>();
                for (Object o : (List<Object>) ((Map<String, Object>) parse(Files.readString(f))).get("functions")) { final Map<String, Object> fn = (Map<String, Object>) o; x.put(String.valueOf(fn.get("name")), fn); }
                macInv = x; macInvAt = m;
            }
        } catch (Exception e) { if (macInv == null) macInv = new HashMap<>(); }
        return macInv;
    }
    /** the map's nearest runnable functions for a clause (never-risk ones are skipped: vdos does not run those) */
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> macCandidates(String clause) {
        try {
            final boolean question = isQuestion(clause);                 // grammar: a question wants a reading, an order an action
            final HttpURLConnection con = (HttpURLConnection) URI.create(MAP + "/api/search?mode=both&k=" + (question ? 40 : 10) + "&q=" + URLEncoder.encode(clause, StandardCharsets.UTF_8)).toURL().openConnection();
            con.setConnectTimeout(1000); con.setReadTimeout(5000);
            final Map<String, Object> r = (Map<String, Object>) parse(new String(con.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
            final List<Map<String, Object>> out = new ArrayList<>(), reads = new ArrayList<>();
            for (Object o : (List<Object>) r.get("results")) {
                final Map<String, Object> c = (Map<String, Object>) o; final Map<String, Object> f = macInv().get(String.valueOf(c.get("name")));
                if ("never".equals(c.get("risk")) || f != null && Boolean.FALSE.equals(f.get("wired")) || !verbAgrees(f, clause)) continue;
                if (out.size() < 5) out.add(c);
                if (f != null && Boolean.TRUE.equals(f.get("reads")) && reads.size() < 5) reads.add(c);
            }
            return question && !reads.isEmpty() ? reads : out;
        } catch (Exception e) { return new ArrayList<>(); }                    // the map is not running: the teacher answers as before
    }
    // Model L's reading of every runnable function, kept (the owner: "yes cache it"): the strand (MiniLM, 64 numbers) is kept on disk in
    // mac-strands.bin, the knowledge (Model L, 15,360 numbers) in memory; read in the background when the brain starts, so a pick is a
    // few multiplications (0.009 ms a comparison) instead of five fresh readings (about 20 ms each). Keyed by name + the text read, so a
    // changed description is read again.
    static final Map<String, float[]> macKnow = new ConcurrentHashMap<>(), macStrand = new ConcurrentHashMap<>();
    static String macText(String name, Object doc) { return name.replace('_', ' ') + ". " + doc; }
    static String macKey(String name, Object doc) { return name + "\t" + Integer.toHexString(macText(name, doc).hashCode()); }
    static float[] macKnowOf(String name, Object doc) throws IOException {
        final String key = macKey(name, doc);
        final float[] k = macKnow.get(key); if (k != null) return k;
        float[] st = macStrand.get(key);
        if (st == null) { st = strand(embed(macText(name, doc))); macStrand.put(key, st); }
        final float[] kn; synchronized (LOCK) { kn = gram.know(st); }
        macKnow.put(key, kn);
        return kn;
    }
    @SuppressWarnings("unchecked")
    static void macWarm() {
        final Thread t = new Thread(() -> {
            final long t0 = System.currentTimeMillis();
            final Path f = STATE.resolve("mac-strands.bin");
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(f)))) {
                for (int n = in.readInt(), i = 0; i < n; i++) { final String key = in.readUTF(); final float[] st = new float[in.readInt()]; for (int j = 0; j < st.length; j++) st[j] = in.readFloat(); macStrand.put(key, st); }
            } catch (Exception e) { /* none kept yet */ }
            final int kept = macStrand.size();
            Map<String, Object> map = null;                                  // the same descriptions the map's search gives
            for (int i = 0; i < 60 && map == null; i++) {
                try { final HttpURLConnection con = (HttpURLConnection) URI.create(MAP + "/map.json").toURL().openConnection(); con.setConnectTimeout(1000); con.setReadTimeout(10000);
                      map = (Map<String, Object>) parse(new String(con.getInputStream().readAllBytes(), StandardCharsets.UTF_8)); }
                catch (Exception e) { try { Thread.sleep(1000); } catch (InterruptedException x) { return; } }
            }
            if (map == null) { event("mac: the map did not answer, so Model L reads candidates as they come"); return; }
            int read = 0;
            for (Object o : (List<Object>) map.get("functions")) {
                final Map<String, Object> fn = (Map<String, Object>) o; final String name = String.valueOf(fn.get("name"));
                final Map<String, Object> inv = macInv().get(name);
                if ("never".equals(fn.get("risk")) || inv != null && Boolean.FALSE.equals(inv.get("wired"))) continue;
                try { macKnowOf(name, fn.get("doc")); read++; } catch (IOException e) { /* skip */ }
            }
            if (macStrand.size() > kept) {
                try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(f)))) {
                    out.writeInt(macStrand.size());
                    for (Map.Entry<String, float[]> e : macStrand.entrySet()) { out.writeUTF(e.getKey()); out.writeInt(e.getValue().length); for (float v : e.getValue()) out.writeFloat(v); }
                } catch (IOException e) { /* kept in memory */ }
            }
            event(String.format("mac: Model L read %d functions in %.1f s (%d strands were kept from before)", read, (System.currentTimeMillis() - t0) / 1000.0, kept));
        }, "mac-warm");
        t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY); t.start();
    }
    /** Model L reads the candidates (name + docstring) and takes the one closest to the clause in its own knowledge, if it is closer
     *  than `floor` (the building block's own score, on the same scale: Model L knowledge similarity); floor -1 = nothing else is close */
    static boolean macPick(Step s, double floor) {
        if (s.k == null) return false;
        final long m0 = System.nanoTime();
        s.cands = macCandidates(s.pickText != null ? s.pickText : s.clause);
        final long m1 = System.nanoTime();
        double best = -9, bestBlend = -9; String pick = null;                // choose with Model L + the map's meaning; compare on Model L's own scale
        for (Map<String, Object> c : s.cands) {
            try {
                final float[] kd = macKnowOf(String.valueOf(c.get("name")), c.get("doc"));
                double d = 0; for (int i = 0; i < kd.length && i < s.k.length; i++) d += (double) s.k[i] * kd[i];
                final double ml = d / 8, blend = ml + W_MEANING * (c.get("meaning_score") instanceof Number ? ((Number) c.get("meaning_score")).doubleValue() : 0);
                if (blend > bestBlend) { bestBlend = blend; best = ml; pick = String.valueOf(c.get("name")); }
            } catch (IOException e) { /* that one is skipped */ }
        }
        final double mapMs = (m1 - m0) / 1e6, pickMs = (System.nanoTime() - m1) / 1e6;
        if (pick == null || best <= floor) { event(String.format("map: kept %s (map %.0f ms, Model L %.2f ms)", s.prim, mapMs, pickMs)); return false; }
        event("map: " + s.cands.size() + " candidates, Model L picked " + pick + (floor > -1 ? " over " + s.prim + String.format(" (%.2f vs %.2f)", best, floor) : "")
            + String.format(" (map %.0f ms, Model L %.2f ms)", mapMs, pickMs));
        s.prim = "mac:" + pick; s.who = "Model L"; s.sim = Math.max(s.sim, TAU); args(s);
        return true;
    }
    static final java.util.regex.Pattern QUIT_WORDS = java.util.regex.Pattern.compile("(?i)\\b(?:quit|close|exit|kill|stop|shut)\\b");
    static final java.util.regex.Pattern OPEN_WORDS = java.util.regex.Pattern.compile("(?i)\\b(?:open|launch|start|show|run|load|bring up|pull up|fire up|switch to|go to)\\b");
    static boolean verbAgrees(Map<String, Object> f, String clause) {
        if (f == null || !"app".equals(f.get("kind"))) return true;
        final String n = String.valueOf(f.get("name"));
        return n.endsWith("_quit") ? QUIT_WORDS.matcher(clause).find() : !n.endsWith("_open") || OPEN_WORDS.matcher(clause).find();
    }
    // ---- decoding new tasks (the owner, 1 Dec 2026: "now model should have everything it need to generalise from the code of mac now it
    // should be able decode new tasks too"): a request names things the Mac can read and things it can do. A phrase that names a reading
    // ("my battery level", "the song that's playing", "the time") becomes a step of its own, found in mac.py by the map and Model L, and its
    // result goes into the next function ("send my battery level to kabir" = battery_status, then whatsapp_send_message with its words).
    // Nothing here was taught: the readings and the actions are functions of mac.py, and grammar says how they join.
    static final double PRODUCER_MIN = 0.43;     // the map's meaning score for "names a reading": readings 0.47-0.88, messages up to 0.36 (11 + 14 phrases); fresh phrases: 17 of 18
    static final java.util.regex.Pattern WH_THING = java.util.regex.Pattern.compile("(?i)^(?:what|what's|whats|which|how|how's|hows|when)\\b");
    static final java.util.regex.Pattern OTHER_PEOPLE = java.util.regex.Pattern.compile("(?i)\\b(?:you|u|your|you're|youre|we|we're|our|us|he|he's|she|she's|they|they're|their|him|her|them)\\b");
    static final java.util.regex.Pattern SENTENCE = java.util.regex.Pattern.compile("(?i)\\b(?:i|i'm|im|i'll|i've|me|is|are|was|were|am|be|been|being|will|would|shall|should|can|could|may|might|must|do|does|did|has|have|had"
        + "|won't|can't|cant|don't|dont|didn't|isn't|aren't|wasn't|it's|that's|there's|here's|let's|died|dead|broke|broken|crashed|stopped|finished|ended|arrived|reached|gone|lost"
        + "|stolen|ready|done|fixed|late|please|thanks|thank|sorry|congrats|congratulations|love|miss|hope|wish|happy|good|great|nice|ok|okay|hi|hello|hey|bye)\\b");
    static final java.util.regex.Pattern SECRET = java.util.regex.Pattern.compile("(?i)\\b(?:password|passwords|passcode|passwd|otp|pin|secret|secrets)\\b");
    static final java.util.regex.Pattern ABOUT_ELSE = java.util.regex.Pattern.compile("(?i)\\b(?:of|in|at|for|from|about|with|on|to)\\s+(?:the\\s+|my\\s+|a\\s+|an\\s+|this\\s+|that\\s+|our\\s+|his\\s+|her\\s+|their\\s+)?([a-z][a-z'-]*)");
    static final Set<String> MAC_WORDS = Set.of("mac", "macos", "macbook", "laptop", "computer", "spotify", "music", "itunes", "wifi", "wi-fi", "network", "internet", "screen", "system", "device", "it", "now", "here");
    /** does the phrase name a thing the Mac can read ("my battery level", "the song that's playing", "what time it is"), rather than say
     *  something to a person ("i will be late", "my phone battery is dead", "the time of the meeting")? grammar first; the map decides after */
    static boolean namesAThing(String phrase) {
        final String p = phrase.replace('\u2019', '\'').trim().replaceAll("[?!.]+$", "");
        if (p.isEmpty() || p.split("\\s+").length > 8 || OTHER_PEOPLE.matcher(p).find() || SECRET.matcher(p).find()) return false;
        final java.util.regex.Matcher m = ABOUT_ELSE.matcher(p);
        while (m.find()) if (!MAC_WORDS.contains(m.group(1).toLowerCase())) return false;     // "of the meeting", "in the car": about something else
        if (WH_THING.matcher(p).find()) return true;                                         // "what song is playing", "how long my mac has been on"
        return !SENTENCE.matcher(p.replaceAll("(?i)\\s+(?:that|which|who)(?:'s|\\s+is|\\s+are|\\s+was)?\\b.*$", "")).find();   // "the song that's playing" -> "the song"
    }
    static boolean needsNothing(Map<String, Object> f) {
        final String sig = String.valueOf(f.getOrDefault("args", "")).trim();
        if (sig.isEmpty()) return true;
        for (String p : sig.split(",\\s*(?=\\w+\\s*:)")) if (!p.contains("=")) return false;
        return true;
    }
    /** the readings (functions that read and need nothing) a phrase names, best first: Model L + the map's meaning, as for actions;
     *  only those the map finds close enough in meaning; up to 3, so one that cannot answer now passes to the next */
    @SuppressWarnings("unchecked")
    static List<String> producersFor(String phrase) {
        final List<String> out = new ArrayList<>();
        try {
            final HttpURLConnection con = (HttpURLConnection) URI.create(MAP + "/api/search?mode=both&k=40&q=" + URLEncoder.encode(phrase, StandardCharsets.UTF_8)).toURL().openConnection();
            con.setConnectTimeout(1000); con.setReadTimeout(5000);
            final Map<String, Object> r = (Map<String, Object>) parse(new String(con.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
            final float[] st = strand(embed(phrase)); final float[] k; synchronized (LOCK) { k = gram.know(st); }
            final List<Object[]> ranked = new ArrayList<>();
            for (Object o : (List<Object>) r.get("results")) {
                final Map<String, Object> c = (Map<String, Object>) o; final String name = String.valueOf(c.get("name"));
                final Map<String, Object> f = macInv().get(name);
                if (f == null || !Boolean.TRUE.equals(f.get("reads")) || "never".equals(f.get("risk")) || Boolean.FALSE.equals(f.get("wired")) || "file".equals(f.get("gives")) || !needsNothing(f)) continue;
                final double meaning = c.get("meaning_score") instanceof Number ? ((Number) c.get("meaning_score")).doubleValue() : 0;
                if (meaning < PRODUCER_MIN) continue;
                final float[] kd = macKnowOf(name, c.get("doc"));
                double d = 0; for (int i = 0; i < kd.length && i < k.length; i++) d += (double) k[i] * kd[i];
                ranked.add(new Object[]{name, d / 8 + W_MEANING * meaning, meaning});
            }
            ranked.sort((a, b) -> Double.compare((Double) b[1], (Double) a[1]));
            for (Object[] x : ranked) if (out.size() < 3) out.add((String) x[0]);
            if (!out.isEmpty()) event(String.format("decode: a phrase names %s (meaning %.2f, %d readings close)", out.get(0), (Double) ranked.get(0)[2], ranked.size()));
        } catch (Exception e) { /* the map is not running: nothing is decoded */ }
        return out;
    }
    static final java.util.regex.Pattern QUOTED = java.util.regex.Pattern.compile("[\"\u201c]([^\"\u201d]+)[\"\u201d]|(?<![A-Za-z])'([^']+)'(?![A-Za-z])");
    /** a name (or group) saved in vdos's contacts: "meera rao", "the team" */
    @SuppressWarnings("unchecked")
    static boolean knownName(String who) {
        if (who == null || who.isBlank()) return false;
        final Map<String, Object> people = (Map<String, Object>) contactsFile().getOrDefault("people", new LinkedHashMap<>()), groups = (Map<String, Object>) contactsFile().getOrDefault("groups", new LinkedHashMap<>());
        for (String w : who.toLowerCase().split("\\s*(?:,|\\band\\b)\\s*")) {
            final String n = w.trim().replaceFirst("^(?:the|my)\\s+", "");
            for (String k : people.keySet()) if (k.equalsIgnoreCase(n)) return true;
            for (String k : groups.keySet()) if (k.equalsIgnoreCase(n)) return true;
        }
        return false;
    }
    static String cleanArg(String v) { return v.replaceAll("(?i)(?:\\s+(?:out loud|aloud|loudly|for me|please|now|right now|on (?:the |my )?(?:mac|screen)))+$", "").trim(); }
    static final java.util.regex.Pattern OBJECT = java.util.regex.Pattern.compile("(?i)\\b(?:for|about|called|named|saying|that says|to say|say|read out|read|with)\\s+(.+)$");
    /** "search the web for the song that's playing", "say the time out loud": the phrase naming a reading is split off before the map is
     *  asked, so the map and Model L pick the action for "search the web for it" / "say it out loud"; the reading becomes its own step */
    static void splitProducer(Step s) throws IOException {
        if (s.locked || isQuestion(s.clause) || QUOTED.matcher(s.clause).find()) return;
        final java.util.regex.Matcher m = OBJECT.matcher(s.clause.trim().replaceAll("[?!.]+$", ""));
        if (!m.find()) return;
        final String obj = cleanArg(m.group(1).trim());
        if (obj.isEmpty() || !namesAThing(obj)) return;
        final List<String> names = producersFor(obj);
        if (names.isEmpty()) return;
        s.prodPhrase = obj; s.prodNames = names;
        final String c = s.clause.trim(); final int at = c.toLowerCase().lastIndexOf(obj.toLowerCase());
        s.pickText = at >= 0 ? (c.substring(0, at) + "it" + c.substring(at + obj.length())).trim() : c;
        s.v = embed(s.pickText); s.st = strand(s.v);
        synchronized (LOCK) { s.k = gram.know(s.st); if (s.sim >= 0 && gram.names.contains(s.prim)) s.sim = gram.sim(s.k, gram.names.indexOf(s.prim)); }
    }
    static final Set<String> ONLY_A_REF = Set.of("it", "that", "this", "the result", "result", "them", "the answer", "that one");
    static final Set<String> NOT_TEXT = Set.of("person", "url", "path", "number", "name", "phone", "memory", "video", "on", "level");
    static final java.util.regex.Pattern ASKING = java.util.regex.Pattern.compile("(?i)^(?:can you |could you |please |pls )?(?:ask|remind)\\b");
    @SuppressWarnings("unchecked")
    static Map<String, Object> argsOf(String content) { try { return new LinkedHashMap<>((Map<String, Object>) parse(content == null || content.isBlank() ? "{}" : content)); } catch (Exception e) { return new LinkedHashMap<>(); } }
    /** after the grammar and the map: what a send, a copy or an action's text names, when it names a reading, becomes the step before it */
    static void expandProducers(Pending2 g) {
        for (int i = 0; i < g.plan.size(); i++) {
            final Step s = g.plan.get(i);
            if (s.decoded) continue;
            String phrase = null, param = null;
            final String c0 = s.content == null ? "" : s.content.trim(), cr = c0.toLowerCase().replaceAll("^(?:the|a|an|my|this|that)\\s+", "");
            final boolean onlyRef = c0.isEmpty() || ONLY_A_REF.contains(c0.toLowerCase()) || cr.equals("link") || cr.endsWith(" link") || cr.startsWith("meet");
            if (s.prim.equals("send") && !c0.isEmpty() && !ASKING.matcher(s.clause.trim()).find() && !FILE_OBJECT.matcher(c0).find()) {
                if (!s.ref || i == 0 && !onlyRef) phrase = c0;                 // "send my battery level to kabir"; "send kabir the song" with nothing before
            } else if (s.prim.equals("copy") && !c0.isEmpty() && (!s.ref || i == 0 && !onlyRef)) phrase = c0;      // "copy my ip address"
            else if (s.prim.startsWith("mac:")) {
                final Map<String, Object> f = macInv().get(s.prim.substring(4));
                if (f == null || Boolean.TRUE.equals(f.get("reads"))) continue;
                final Map<String, Object> a = argsOf(s.content);
                for (Map.Entry<String, Object> e : a.entrySet()) {
                    if (!(e.getValue() instanceof String) || NOT_TEXT.contains(e.getKey())) continue;
                    final String v = ((String) e.getValue()).trim();
                    if (i > 0 && ONLY_A_REF.contains(v.toLowerCase())) { a.put(e.getKey(), "@produced"); s.content = json(a); s.ref = true; break; }   // "... and say it out loud"
                    phrase = v; param = e.getKey(); break;
                }
            }
            if (phrase == null) continue;
            final List<String> names = s.prodNames != null && phrase.equalsIgnoreCase(s.prodPhrase) ? s.prodNames : namesAThing(phrase) ? producersFor(phrase) : List.of();
            if (names.isEmpty()) continue;
            final Step f = new Step(); f.prim = "mac:" + names.get(0); f.alts = names; f.clause = phrase; f.who = "Model L"; f.sim = TAU; f.content = "{}"; f.decoded = true;
            g.plan.add(i, f); i++;
            if (param != null) { final Map<String, Object> a = argsOf(s.content); a.put(param, "@produced"); s.content = json(a); }
            s.ref = true;
        }
    }
    /** a reading that cannot answer now: an app that is closed, an AppleScript error, a reference instead of a value ("current track") */
    static boolean usable(String name, String o) {
        if (o.isBlank() || o.equals("Done.")) return false;
        final String lo = o.toLowerCase();
        if (lo.equals("not running") || lo.equals("missing value") || lo.contains("execution error") || lo.contains(" of application \"") || lo.startsWith("\u00abclass")) return false;
        return !lo.equals(name.replaceFirst("^[a-z0-9]+(?:_[a-z0-9]+)*?_get_", "").replace('_', ' '));
    }
    static boolean givesFile(Step s) { if (s == null || !s.prim.startsWith("mac:")) return false; final Map<String, Object> f = macInv().get(s.prim.substring(4)); return f != null && "file".equals(f.get("gives")); }
    static String pathIn(String out) {
        if (out == null) return null;
        final java.util.regex.Matcher m = java.util.regex.Pattern.compile("(/(?:[^\\n/]+/)*[^\\n/]+\\.[A-Za-z0-9]{2,5})\\s*$").matcher(out.strip());
        return m.find() ? m.group(1) : null;
    }
    static String shortVal(String v) { final String t = v.strip().replaceAll("\\s*\\n\\s*", " \u00b7 "); return t.length() > 90 ? t.substring(0, 89) + "\u2026" : t; }
    /** a step's result as the next function's input: one line; a link stays only for a message or the clipboard ("search the web for the
     *  song that's playing" searches "Sayonara by Tipper", not its Spotify address) */
    static String boundValue(String produced, String fn) {
        String v = produced.strip().replaceAll("\\s*\\n\\s*", " \u00b7 ");
        if (!Set.of("whatsapp_send_message", "copy_text").contains(fn)) v = v.replaceAll("\\s*https?://\\S+", "").trim();
        return v.length() > 1000 ? v.substring(0, 1000) : v;
    }
    static String bindProduced(String content, String produced, String fn) {
        if (content == null || !content.contains("@produced")) return content;
        final Map<String, Object> a = argsOf(content);
        for (Map.Entry<String, Object> e : a.entrySet()) if ("@produced".equals(e.getValue())) e.setValue(produced == null ? null : boundValue(produced, fn));
        return json(a);
    }
    static String producedText(String content, Step before, String fn) {      // how "@produced" shows in the plan
        return before != null && before.preOut != null ? "\u201c" + shortVal(boundValue(before.preOut, fn)) + "\u201d" : "its result";
    }
    /** values for a mac.py function's parameters, read from the clause: a number for a number, on/off for a flag, and for text the
     *  quoted words, or the words after for/about/called/saying/say, or an address for a url; a missing one shows in the plan */
    static String macArgs(String fn, String clause) {
        final Map<String, Object> f = macInv().get(fn); final Map<String, Object> out = new LinkedHashMap<>();
        if (f == null) return "{}";
        final String sig = String.valueOf(f.getOrDefault("args", "")).trim();
        if (sig.isEmpty() || sig.startsWith("*")) return "{}";
        final String lo = clause.toLowerCase();
        for (String p : sig.split(",\\s*(?=\\w+\\s*:)")) {
            final java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\w+)\\s*:\\s*(\\w+)(\\s*=.*)?$").matcher(p.trim());
            if (!m.find()) continue;
            final String name = m.group(1), type = m.group(2); final boolean optional = m.group(3) != null;
            if (type.equals("int") || type.equals("float")) {
                final java.util.regex.Matcher n = java.util.regex.Pattern.compile("(\\d+(?:\\.\\d+)?)").matcher(lo);
                if (n.find()) out.put(name, type.equals("int") ? (Object) (int) Double.parseDouble(n.group(1)) : (Object) Double.parseDouble(n.group(1)));
            } else if (type.equals("bool")) {
                if (lo.matches(".*\\b(?:off|disable|no|false|stop|light)\\b.*")) out.put(name, false);
                else if (lo.matches(".*\\b(?:on|enable|yes|true|start|dark)\\b.*")) out.put(name, true);
            } else if (type.equals("str")) {
                String v = null;
                final java.util.regex.Matcher q = QUOTED.matcher(clause);
                if (q.find()) v = q.group(1) != null ? q.group(1) : q.group(2);
                if (v == null && name.equals("url")) { final java.util.regex.Matcher u = java.util.regex.Pattern.compile("(?i)\\b((?:https?://)?[a-z0-9-]+(?:\\.[a-z0-9-]+)+(?:/\\S*)?)").matcher(clause); if (u.find()) v = u.group(1).startsWith("http") ? u.group(1) : "https://" + u.group(1); }
                if (v == null) { final java.util.regex.Matcher a = java.util.regex.Pattern.compile("(?i)\\b(?:for|about|called|named|saying|that says|to say|say|with)\\s+(.+)$").matcher(clause); if (a.find()) v = a.group(1).trim(); }
                if (v != null && !v.isBlank()) { q.reset(); out.put(name, q.find() ? v.replaceAll("[?!.]+$", "") : cleanArg(v.replaceAll("[?!.]+$", ""))); }   // quoted words stay as said
            }
            if (!out.containsKey(name) && !optional) out.put(name, null);
        }
        return json(out);
    }
    @SuppressWarnings("unchecked")
    static String macArgText(String argsJson, String eq) {
        try {
            final Map<String, Object> a = (Map<String, Object>) parse(argsJson == null || argsJson.isBlank() ? "{}" : argsJson);
            final List<String> l = new ArrayList<>();
            for (Map.Entry<String, Object> e : a.entrySet()) { Object v = e.getValue(); if (v instanceof Double && (Double) v == Math.rint((Double) v)) v = ((Double) v).longValue();
                l.add(e.getKey() + eq + (v == null ? "?" : v instanceof String ? "\u201c" + v + "\u201d" : v)); }
            return String.join(", ", l);
        } catch (Exception e) { return ""; }
    }
    /** the step as vdos asks it: the function's docstring as a question, with its values */
    static String macAsk(Step s) {
        final Map<String, Object> f = macInv().get(s.prim.substring(4));
        String d = f == null ? s.prim.substring(4) : String.valueOf(f.get("doc")).split("(?<=[.!?])\\s")[0].replaceAll("[.!?]+$", "");
        if (d.length() > 1) d = Character.toLowerCase(d.charAt(0)) + d.substring(1);
        final String a = macArgText(s.content, " ");
        return d + (a.isEmpty() ? "" : " (" + a + ")") + " on the Mac";
    }
    /** run one mac.py function through run.py (argv only, no shell; run.py refuses never-risk functions) */
    static Map<String, Object> macRun(String fn, String argsJson) { return macRun(fn, argsJson, Map.of()); }
    static Map<String, Object> macRun(String fn, String argsJson, Map<String, String> env) {
        final Map<String, Object> out = new LinkedHashMap<>();
        final List<String> argv = new ArrayList<>(List.of("/usr/bin/python3", "-I", macDir().resolve("run.py").toString(), fn, argsJson == null || argsJson.isBlank() ? "{}" : argsJson));
        if (DRY) argv.add("--dry");
        try {
            final ProcessBuilder pb = new ProcessBuilder(argv).redirectErrorStream(true);
            if (CONTACTS != null) pb.environment().put("VDOS_CONTACTS", CONTACTS);    // the Mac Contacts helper, for names not in contacts.json
            pb.environment().put("VDOS_STATE", STATE.toString());                 // the actions use the brain's own state folder
            if (DRY) pb.environment().put("VDOS_DRY", "1");
            if (FILES_ONLY != null) pb.environment().put("VDOS_FILES_ONLY", FILES_ONLY);
            if (System.getenv("VDOS_FAKE_SELECTION") != null) pb.environment().put("VDOS_FAKE_SELECTION", System.getenv("VDOS_FAKE_SELECTION"));
            pb.environment().putAll(env);
            final Process pr = pb.start();
            final String o = new String(pr.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!pr.waitFor(150, TimeUnit.SECONDS)) { pr.destroyForcibly(); out.put("output", fn + "() took too long."); out.put("exit", 1); return out; }
            final String[] lines = o.strip().split("\n", -1);
            out.put("output", String.join("\n", Arrays.copyOfRange(lines, 0, Math.min(lines.length, 60))));
            out.put("exit", pr.exitValue());
        } catch (Exception e) { out.put("output", "Could not run " + fn + "(): " + e.getMessage()); out.put("exit", 1); }
        event("mac: " + fn + " (exit " + out.get("exit") + ")");
        return out;
    }
    /** the primitives and plain commands, as a command book for the teacher, for one clause */
    static List<Object> gramBook() {
        final List<Object> b = new ArrayList<>();
        final String[][] prim = {{"meet", "vdos:meet-new", "safe", "create a google meet|make a meet"}, {"copy", "vdos:copy", "safe", "copy the link|copy it"},
            {"send", "vdos:whatsapp-message", "confirm", "send hi to ravi|tell priya i am late|send it to rohan"}, {"play", "vdos:spotify-play", "safe", "play kesariya|put on believer"},
            {"call", "vdos:whatsapp-call", "confirm", "call ravi|give priya a call|video call rohan"}};
        for (String[] x : prim) { final Map<String, Object> m = new LinkedHashMap<>(); m.put("name", x[0]); m.put("argv", List.of(x[1])); m.put("risk", x[2]); m.put("say", List.of(x[3].split("\\|"))); b.add(m); }
        for (Map<String, Object> c : book) if (primOf(c) != null && primOf(c).startsWith("cmd:")) { final Map<String, Object> m = new LinkedHashMap<>(); m.put("name", c.get("name")); m.put("argv", c.get("argv")); m.put("risk", c.get("risk")); m.put("say", c.get("say")); b.add(m); }
        return b;
    }
    @SuppressWarnings("unchecked")
    static boolean teachClause(Step s, List<String> rejected) {
        if (s.cands == null) s.cands = macCandidates(s.clause);
        final List<Object> book = gramBook();
        for (Map<String, Object> c : s.cands) {                          // the map's candidates for this clause, so the teacher can pick one
            final Map<String, Object> m = new LinkedHashMap<>(); m.put("name", "mac:" + c.get("name")); m.put("argv", List.of("vdos:mac", String.valueOf(c.get("name"))));
            m.put("risk", c.get("risk")); m.put("say", List.of(String.valueOf(c.get("doc")))); book.add(m);
        }
        final Map<String, Object> t = askTeacherWith(s.clause, rejected, book);
        final String kind = String.valueOf(t.get("kind")), name = String.valueOf(t.get("name"));
        String prim = null;
        if ("command".equals(kind)) prim = Set.of("meet", "copy", "send", "play", "call").contains(name) ? name
            : name.startsWith("mac:") && macInv().containsKey(name.substring(4)) ? name : cmd(name) != null ? "cmd:" + name : null;
        else if ("recipe".equals(kind)) {
            final List<String> argv = strs(t.get("argv"));
            if (!argv.isEmpty() && argv.get(0).startsWith("vdos:")) prim = argv.get(0).equals("vdos:meet-new") ? "meet" : argv.get(0).equals("vdos:spotify-play") ? "play" : argv.get(0).equals("vdos:whatsapp-message") ? "send" : argv.get(0).equals("vdos:whatsapp-call") ? "call" : null;
            else if (!argv.isEmpty() && !"never".equals(risk(argv, "safe"))) {
                String nm = clean(String.valueOf(t.getOrDefault("name", "new command"))); if (cmd(nm) != null) nm = nm + " 2";
                final Map<String, Object> rc = new LinkedHashMap<>(); rc.put("name", nm); rc.put("argv", argv); rc.put("risk", risk(argv, "safe"));
                rc.put("say", new ArrayList<>(List.of(s.clause))); rc.put("by", t.getOrDefault("by", "claude"));
                synchronized (LOCK) { book.add(rc); try { saveBook(); } catch (IOException e) { /* kept in memory */ } }
                prim = "cmd:" + nm;
            }
        }
        if (prim == null) return false;
        s.prim = prim; s.who = "claude".equals(String.valueOf(t.get("by"))) ? "Claude" : "Stand-in teacher";
        args(s); return true;
    }
    @SuppressWarnings("unchecked")
    static Map<String, Object> askTeacherWith(String text, List<String> rejected, List<Object> b) {
        try {
            final Map<String, Object> q = new LinkedHashMap<>(); q.put("request", text); q.put("rejected", rejected); q.put("book", b);
            final HttpURLConnection con = (HttpURLConnection) URI.create(TEACHER + "/ask").toURL().openConnection();
            con.setRequestMethod("POST"); con.setDoOutput(true); con.setConnectTimeout(2000); con.setReadTimeout(150000);
            con.setRequestProperty("Content-Type", "application/json"); con.setRequestProperty("X-VDOS-Token", TOKEN);
            try (OutputStream os = con.getOutputStream()) { os.write(json(q).getBytes(StandardCharsets.UTF_8)); }
            return (Map<String, Object>) parse(new String(con.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        } catch (Exception e) { final Map<String, Object> m = new LinkedHashMap<>(); m.put("kind", "cant"); m.put("by", "none"); return m; }
    }
    /** the grammar's answer to a request, or null to leave it to the old whole-task path */
    static Map<String, Object> grammarHear(String text, String req) throws IOException {
        if (gram == null || gram.names.isEmpty()) return null;
        final Pending2 g = new Pending2(); g.text = text; g.req = req;
        for (String c : clauses(text)) g.plan.add(classify(c));
        boolean taught = false;
        for (Step s : g.plan) {
            if (!"Grammar".equals(s.who) && !"Memory".equals(s.who)) splitProducer(s);   // a phrase naming a reading is split off before the map is asked
            if (s.sim < TAU) { if (macPick(s, -1)) continue; if (!teachClause(s, new ArrayList<>())) return null; taught = true; }
            else if (!s.locked && !"Grammar".equals(s.who) && !"Memory".equals(s.who)) macPick(s, s.sim);   // the map may know better: Model L compares on one scale
        }
        expandFileSends(g);
        expandProducers(g);
        preRun(g);
        return offerPlan(g, taught);
    }
    static Map<String, Object> offerPlan(Pending2 g, boolean taught) {
        if (g.plan.size() == 1 && g.plan.get(0).prim.equals("mac:find_file") && g.plan.get(0).preOut != null) {
            final Step s = g.plan.get(0); final Map<String, Object> a = new LinkedHashMap<>();
            a.put("tier", "modell"); a.put("who", "Model L"); a.put("kind", "answer");
            if (s.choices == null || s.choices.isEmpty()) { a.put("text", s.preOut); return a; }
            final StringBuilder b = new StringBuilder("Files like \u201c" + memoryOf(s.content) + "\u201d, best first:");
            for (int i = 0; i < s.choices.size(); i++) b.append("\n").append(choiceLine(s.choices.get(i), i + 1));
            b.append("\nSay which one and who gets it, like \u201csend 2 to Ravi\u201d.");
            a.put("text", b.toString()); lastProduced = s.preOut; lastProducedAt = System.currentTimeMillis();
            return a;
        }
        for (Step s : g.plan) if (s.prim.equals("mac:find_file") && s.preOut != null && (s.preProduced == null || fileOf(s.preProduced) == null) && (s.choices == null || s.choices.isEmpty())) {
            final Map<String, Object> a = new LinkedHashMap<>(); a.put("tier", "modell"); a.put("who", "Model L"); a.put("kind", "answer");
            a.put("text", "I couldn't find a file like \u201c" + memoryOf(s.content) + "\u201d, so nothing will be sent. Say more of its name, or where it is.");
            return a;
        }
        for (Step s : g.plan) if (s.decoded && s.preFail != null) {
            final Map<String, Object> a = new LinkedHashMap<>(); a.put("tier", "modell"); a.put("who", "Model L"); a.put("kind", "answer");
            boolean sends = false; for (Step x : g.plan) sends |= x.prim.equals("send");
            a.put("text", cap1(s.preFail.replaceAll("[.!]+$", "")) + (sends ? ", so nothing will be sent." : ", so I did nothing."));
            return a;
        }
        String risk = "safe"; for (Step s : g.plan) { final String r = stepRisk(s); if (rank(r) > rank(risk)) risk = r; }
        final Map<String, Object> out = new LinkedHashMap<>();
        if ("never".equals(risk)) { out.put("kind", "cant"); out.put("text", "Part of that is never run by voice."); return out; }
        gpending.put(g.id, g);
        for (Step s : g.plan) if (s.choices != null && !s.choices.isEmpty()) lastFilePlan = g.id;
        record(g.req, taught ? "claude" : "modell");
        String who = taught ? "Claude" : "Model L"; boolean allA = true; for (Step s : g.plan) if (!"All Net".equals(s.who)) allA = false;
        if (!taught && allA) who = "All Net";
        boolean allG = true; for (Step s : g.plan) if (!"Grammar".equals(s.who)) allG = false;
        if (!taught && allG) who = "Grammar";
        out.put("id", g.id); out.put("tier", taught ? "claude" : "modell"); out.put("who", who); out.put("kind", "command");
        out.put("command", g.plan.size() == 1 ? (g.plan.get(0).prim.startsWith("cmd:") ? g.plan.get(0).prim.substring(4) : g.plan.get(0).prim) : g.plan.size() + " steps");
        boolean click = false; for (Step s : g.plan) if (!"safe".equals(stepRisk(s)) && !s.prim.equals("send") && !s.prim.equals("call")) click = true;
        out.put("argv", planText(g.plan)); out.put("ask", askText(g.plan)); out.put("risk", risk); out.put("needsClick", click); out.put("auto", false);
        final List<String> steps = new ArrayList<>(); for (Step s : g.plan) steps.add(s.prim); out.put("steps", steps);   // what each step is (the app's forms)
        for (Step s : g.plan) if (s.choices != null && s.choices.size() > 1 && !s.all) {      // "send these": no choice to make
            final List<String> lines = new ArrayList<>(); for (int i = 0; i < s.choices.size(); i++) lines.add(choiceLine(s.choices.get(i), i + 1));
            out.put("choices", lines); break;
        }
        return out;
    }
    static Map<String, Object> grammarConfirm(String id, boolean yes) throws IOException {
        final Pending2 g = gpending.remove(id);
        if (g == null) return Map.<String, Object>of("kind", "cant", "text", "That offer has expired.");
        if (!yes) {                                                     // "Not that": the teacher reads each clause again
            for (Step s : g.plan) { final String was = s.prim; if (!teachClause(s, new ArrayList<>(List.of(was.startsWith("cmd:") ? was.substring(4) : was)))) s.prim = was; }
            final Pending2 g2 = new Pending2(); g2.text = g.text; g2.req = g.req; g2.plan = g.plan;
            if (g.req != null) record(g.req, "claude");
            return offerPlan(g2, true);
        }
        String produced = null; final StringBuilder o = new StringBuilder(); int exit = 0;
        for (int i = 0; i < g.plan.size(); i++) {
            final Step s = g.plan.get(i);
            Map<String, Object> r;
            switch (s.prim) {
                case "meet": {                                            // every action below is a function in mac.py, run by run.py
                    r = macRun("meet_new", "{}");
                    final java.util.regex.Matcher mm = java.util.regex.Pattern.compile("https://meet\\.google\\.com/[a-z]{3}-[a-z]{4}-[a-z]{3}").matcher(String.valueOf(r.get("output")));
                    produced = mm.find() ? "Join my Google Meet: " + mm.group() : null; break;
                }
                case "copy": {
                    final String v = !s.ref && s.content != null && !s.content.isEmpty() ? s.content : produced != null ? produced : lastMeet();
                    if (v == null) { r = new LinkedHashMap<>(); r.put("output", "Nothing to copy yet."); r.put("exit", 1); }
                    else r = macRun("copy_text", json(Map.of("text", v)));
                    break;
                }
                case "send": {
                    if (s.ref && i > 0 && g.plan.get(i - 1).all) {                 // "send these to kabir": every file selected in Finder
                        final StringBuilder all = new StringBuilder(); int bad = 0;
                        for (Map<String, Object> f : g.plan.get(i - 1).choices) {
                            final Map<String, Object> one = macRun("whatsapp_send_file", json(Map.of("person", s.people, "path", String.valueOf(f.get("path")))));
                            all.append(all.length() == 0 ? "" : "\n").append(one.get("output")); if (!Integer.valueOf(0).equals(one.get("exit"))) bad++;
                        }
                        r = new LinkedHashMap<>(); r.put("output", all.toString()); r.put("exit", bad == 0 ? 0 : 1); break;
                    }
                    String file = s.ref ? fileOf(produced) : null;               // the step before found a file: send the file
                    if (file == null && s.ref && i > 0 && givesFile(g.plan.get(i - 1)) && pathIn(produced) != null) {   // a screenshot: the file it saved
                        r = macRun("whatsapp_send_file", json(Map.of("person", s.people, "path", pathIn(produced)))); break;
                    }
                    if (file == null && s.ref && produced == null) file = fileOf(lastProduced());   // "send it to kabir" after "find the zebra report"
                    if (file == null && i > 0 && g.plan.get(i - 1).prim.equals("mac:find_file")) { r = new LinkedHashMap<>(); r.put("output", "I couldn't find a file like that, so nothing was sent."); r.put("exit", 1); break; }
                    if (file != null) { r = macRun("whatsapp_send_file", json(Map.of("person", s.people, "path", file))); break; }
                    final String content = s.ref ? (produced != null ? produced : lastMeet()) : cap1(s.content);
                    if (content == null || content.isEmpty()) { r = new LinkedHashMap<>(); r.put("output", "Send what? Say the message, like \"send hi to Ravi\"."); r.put("exit", 1); }
                    else r = macRun("whatsapp_send_message", json(Map.of("person", s.people, "text", content)));
                    break;
                }
                case "play": {
                    r = macRun("spotify_play_song", json(Map.of("song", s.content)));
                    final java.util.regex.Matcher sm = java.util.regex.Pattern.compile("https://open\\.spotify\\.com/track/\\w+").matcher(String.valueOf(r.get("output")));
                    if (sm.find()) produced = sm.group();
                    break;
                }
                case "call": r = macRun("whatsapp_call", json(Map.of("person", s.people, "video", "video".equals(s.content)))); break;
                default: {
                    if (s.prim.startsWith("mac:") && s.preOut != null) { r = new LinkedHashMap<>(); r.put("output", s.preOut); r.put("exit", 0); produced = s.preProduced; break; }
                    if (s.prim.startsWith("mac:")) { r = macRun(s.prim.substring(4), bindProduced(s.content, produced, s.prim.substring(4))); final String o2 = String.valueOf(r.get("output")).trim(); produced = o2.length() > 400 ? o2.substring(0, 400) : o2; break; }
                    final Map<String, Object> c = cmd(s.prim.substring(4));
                    if (c == null) { r = new LinkedHashMap<>(); r.put("output", "That command is gone."); r.put("exit", 1); break; }
                    final int lines = c.get("lines") instanceof Double ? ((Double) c.get("lines")).intValue() : 40;
                    r = run(resolve(c, slotFor(c, s.clause)), lines);
                    final String outp = String.valueOf(r.get("output")).trim(); produced = outp.length() > 400 ? outp.substring(0, 400) : outp;
                }
            }
            if (r.get("exit") instanceof Number && ((Number) r.get("exit")).intValue() != 0) exit = 1;
            o.append(o.length() == 0 ? "" : "\n").append(g.plan.size() > 1 ? circ(i + 1) + " " : "").append(String.valueOf(r.get("output")).trim());
            event("grammar step " + s.prim + ": exit " + r.get("exit"));
            final boolean worked = !(r.get("exit") instanceof Number) || ((Number) r.get("exit")).intValue() == 0;
            if (!worked || s.st == null) continue;                        // a step that failed is no lesson; a step vdos added has no words of its own
            synchronized (LOCK) {                                         // the clause is a lesson for its building block
                gram.learn(s.st, s.k, s.prim);
                if (s.v != null) memAdd(s.v, s.prim);
                if (s.A != null) { final int[] v = gTrustA.computeIfAbsent(s.A, x -> new int[2]); v[0]++; if (s.A.equals(s.prim)) v[1]++; }
                if (s.L != null) { final int[] v = gTrustL.computeIfAbsent(s.L, x -> new int[2]); v[0]++; if (s.L.equals(s.prim)) v[1]++; }
            }
            addVerb(s.clause);
        }
        if (produced != null) { lastProduced = produced; lastProducedAt = System.currentTimeMillis(); }
        saver.submit(() -> { try { saveGram(); } catch (Exception e) { e.printStackTrace(); } });
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", g.id); out.put("output", o.toString()); out.put("exit", exit); out.put("learned", g.plan.size() + " clause" + (g.plan.size() > 1 ? "s" : "")); out.put("stage", "modell"); out.put("streak", 0); out.put("graduate", GRADUATE);
        return out;
    }
    /** forget the lessons of block `prim` that are unlike `keep` (wrong lessons from failed runs): from the memory and from the rehearsals */
    static Map<String, Object> gramForget(String prim, String keep) throws IOException {
        final double[] kv = embed(keep); final float[] ku = unit(kv); final float[] kst = strand(kv);
        int memGone = 0, snapGone = 0;
        synchronized (memVec) {
            for (int j = memVec.size() - 1; j >= 0; j--) if (memPrim.get(j).equals(prim)) {
                double d = 0; final float[] m = memVec.get(j); if (m.length == ku.length) for (int i = 0; i < ku.length; i++) d += ku[i] * m[i];
                if (d < 0.8) { memVec.remove(j); memPrim.remove(j); memGone++; }
            }
        }
        synchronized (LOCK) {
            final int o = gram.names.indexOf(prim);
            if (o >= 0) {
                final float[] kk = gram.know(kst);
                snapGone = (int) gram.snaps.stream().filter(sn -> sn.who == o && cosK(sn.know, kk) < 0.8).count();
                gram.snaps.removeIf(sn -> sn.who == o && cosK(sn.know, kk) < 0.8);
            }
        }
        saveGram();
        event("forgot " + memGone + " remembered and " + snapGone + " rehearsed lessons of " + prim);
        return Map.of("memory_removed", memGone, "rehearsals_removed", snapGone);
    }
    static double cosK(float[] a, float[] b) { double d = 0; for (int i = 0; i < Math.min(a.length, b.length); i++) d += a[i] * b[i]; return d / Eyes.GENES; }
    static void saveGram() throws IOException {
        synchronized (LOCK) {
            gram.save(STATE.resolve("grammar.bin").toFile());
            try (java.io.DataOutputStream o = new java.io.DataOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(STATE.resolve("grammar-memory.bin"))))) {
                synchronized (memVec) { o.writeInt(memVec.size()); for (int j = 0; j < memVec.size(); j++) { o.writeUTF(memPrim.get(j)); o.writeInt(memVec.get(j).length); for (float f : memVec.get(j)) o.writeFloat(f); } }
            }
            final Map<String, Object> m = new LinkedHashMap<>(); m.put("verbs", new ArrayList<>(VERBS)); m.put("trustA", counts(gTrustA)); m.put("trustL", counts(gTrustL));
            Files.writeString(STATE.resolve("grammar.json"), json(m));
        }
    }
    @SuppressWarnings("unchecked")
    static void loadGram(Path p) throws IOException {
        final Map<String, Object> m = (Map<String, Object>) parse(Files.readString(p));
        VERBS.addAll(strs(m.get("verbs")));
        final Path mf = STATE.resolve("grammar-memory.bin");
        if (Files.exists(mf)) try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(mf)))) {
            final int n = in.readInt(); for (int j = 0; j < n; j++) { final String pr = in.readUTF(); final float[] f = new float[in.readInt()]; for (int i = 0; i < f.length; i++) f[i] = in.readFloat(); memPrim.add(pr); memVec.add(f); }
        }
        for (String side : new String[]{"trustA", "trustL"}) {
            final Map<String, int[]> into = side.equals("trustA") ? gTrustA : gTrustL;
            for (Map.Entry<String, Object> e : ((Map<String, Object>) m.getOrDefault(side, Map.of())).entrySet()) { final List<Object> v = (List<Object>) e.getValue(); into.put(e.getKey(), new int[]{((Double) v.get(0)).intValue(), ((Double) v.get(1)).intValue()}); }
        }
    }

    // ---- what may run --------------------------------------------------------------------------------------------------------------
    static final Set<String> SAFE = Set.of("ls", "pwd", "date", "cal", "uptime", "whoami", "hostname", "sw_vers", "df", "du", "vm_stat", "pmset",
        "ipconfig", "ping", "ps", "which", "wc", "file", "stat", "mdfind", "find", "say", "system_profiler", "sysctl", "top", "uname");
    static final Set<String> CONFIRM = Set.of("cat", "head", "tail", "grep", "python3", "python", "node", "npm", "npx", "pytest", "make", "swift",
        "brew", "curl", "kill", "pkill", "code");
    static final Set<String> GIT_SAFE = Set.of("status", "log", "diff", "show", "branch", "remote", "shortlog", "describe", "blame", "rev-parse", "ls-files");
    static final Set<String> GIT_CONFIRM = Set.of("add", "commit", "pull", "fetch", "push", "stash", "switch");
    static int rank(String r) { return "never".equals(r) ? 2 : "confirm".equals(r) ? 1 : 0; }
    /** the stricter of the book's risk and vdos's own rules */
    static String risk(List<String> argv, String declared) { final String p = policy(argv); return rank(p) >= rank(declared) ? p : declared; }
    static String policy(List<String> argv) {
        if (argv.isEmpty()) return "never";
        final String p = argv.get(0); final List<String> rest = argv.subList(1, argv.size());
        if ((p.startsWith("python") && rest.contains("-c")) || (p.equals("node") && (rest.contains("-e") || rest.contains("--eval")))) return "never";
        switch (p) {
            case "open":
                for (String x : rest) if (x.equals("-a") || x.startsWith("http://") || x.startsWith("https://") || x.startsWith("spotify:")) return "safe";
                return "confirm";
            case "vdos:spotify-play":                                    // vdos's own fixed action: the song is only ever a quoted search
            case "vdos:whatsapp-open":                                   // brings the one WhatsApp Web tab forward
            case "vdos:meet-new":                                        // opens a new Google Meet in Chrome and reads its link
                return "safe";
            case "vdos:meet-share": case "vdos:whatsapp": case "vdos:whatsapp-next": case "vdos:save-contact": case "vdos:whatsapp-message": case "vdos:whatsapp-call":
                return "confirm";                                        // messages and calls to people: a spoken yes or a click, then vdos goes
            case "git": {
                if (rest.isEmpty()) return "safe";
                for (String x : rest) if (x.startsWith("--force") || x.equals("-f") || x.equals("--hard") || x.equals("-D") || x.equals("-d") || x.equals("--delete")) return "never";
                final String sub = rest.get(0);
                return GIT_SAFE.contains(sub) ? "safe" : GIT_CONFIRM.contains(sub) ? "confirm" : "never";
            }
            case "find":
                for (String x : rest) if (x.equals("-delete") || x.startsWith("-exec") || x.startsWith("-ok") || x.startsWith("-fprint")) return "never";
                return "safe";
            case "curl":
                for (String x : rest) if (x.startsWith("-d") || x.startsWith("--data") || x.equals("-F") || x.equals("--form") || x.equals("-T") || x.equals("--upload-file")
                    || x.equals("-X") || x.equals("--request") || x.equals("-u") || x.equals("--user") || x.equals("-o") || x.equals("-O") || x.equals("--output")) return "never";
                return "confirm";
            case "sysctl":
                for (String x : rest) if (x.equals("-w") || x.contains("=")) return "never";
                return "safe";
            default:
                return SAFE.contains(p) ? "safe" : CONFIRM.contains(p) ? "confirm" : "never";
        }
    }
    static final Set<String> FILLER = Set.of("can", "could", "would", "will", "you", "please", "me", "just", "now", "hey", "ok", "okay", "for");
    static final Set<String> SLOTSKIP = Set.of("search", "google", "find", "look", "lookup", "web", "the", "online", "please", "for", "up", "on");
    /** the words around the slot: this request without its slot, and the teacher's phrasings without {text} */
    static List<String> frameWords(String text, String slot, List<String> phrases) {
        final Set<String> f = new java.util.LinkedHashSet<>(), sl = new HashSet<>(Arrays.asList(slot.toLowerCase().split("\\s+")));
        for (String w : text.toLowerCase().replaceAll("[^a-z0-9' ]", " ").trim().split("\\s+")) if (!w.isEmpty() && !sl.contains(w)) f.add(w);
        for (String ph : phrases) for (String w : ph.toLowerCase().replace("{text}", " ").replaceAll("[^a-z0-9' ]", " ").trim().split("\\s+")) if (!w.isEmpty()) f.add(w);
        f.add("please");
        return new ArrayList<>(f);
    }
    static String slotFor(Map<String, Object> c, String text) {
        boolean has = false; for (String s : strs(c.get("argv"))) if (s.contains("{text}")) has = true;
        if (!has) return null;
        if (!strs(c.get("argv")).isEmpty() && strs(c.get("argv")).get(0).equals("vdos:whatsapp-message")) return text.trim();   // the action reads the sentence itself
        final String t = text.trim(), lo = t.toLowerCase();
        final List<String> frame = strs(c.get("frame"));
        if (!frame.isEmpty()) {                                   // strip the frame's words from both ends; what is left is the slot
            final String[] w = t.replaceAll("[^A-Za-z0-9' ]", " ").trim().split("\\s+"); int a = 0, b = w.length;
            while (a < b && (frame.contains(w[a].toLowerCase()) || FILLER.contains(w[a].toLowerCase()))) a++;
            while (b > a && (frame.contains(w[b - 1].toLowerCase()) || FILLER.contains(w[b - 1].toLowerCase()))) b--;
            return a < b ? String.join(" ", Arrays.copyOfRange(w, a, b)) : t;
        }
        for (String key : new String[]{" for ", " about "}) { final int i = lo.indexOf(key); if (i >= 0) return t.substring(i + key.length()).trim(); }
        final String[] w = t.split("\\s+"); int skip = 0;
        while (skip < w.length - 1 && SLOTSKIP.contains(w[skip].toLowerCase())) skip++;
        return String.join(" ", Arrays.copyOfRange(w, skip, w.length));
    }
    static List<String> resolve(Map<String, Object> c, String slot) {
        final List<String> out = new ArrayList<>();
        for (String s : strs(c.get("argv"))) {
            if (!s.contains("{text}")) { out.add(s); continue; }
            final String v = slot == null ? "" : slot;
            out.add(s.replace("{text}", s.matches("^[a-z][a-z0-9+.-]*:.*") ? URLEncoder.encode(v, StandardCharsets.UTF_8) : v));   // inside any link: encoded
        }
        return out;
    }
    // ---- a Google Meet, and its link to people on WhatsApp ---------------------------------------------------------------------------
    // vdos opens meet.google.com/new in Chrome and reads the new meeting's link from Chrome's address bar. For each person named, it opens
    // their WhatsApp Web chat with the link already typed. vdos never presses Send: the owner does, in WhatsApp, for every person.
    static volatile String lastLink;
    static volatile long lastLinkAt;
    static volatile String[] askNumber;                                                      // {name, message}: vdos asked for this person's number
    static final java.util.Deque<String[]> waQueue = new ArrayDeque<>();                    // {name, number, message} still to open
    static Map<String, Object> meetNew() {
        final Map<String, Object> out = new LinkedHashMap<>(); out.put("exit", 0);
        if (DRY) { lastLink = "https://meet.google.com/abc-defg-hij"; out.put("output", "(dry run) would create a Google Meet; its link would be like " + lastLink); return out; }
        run(List.of("open", "-a", "Google Chrome", "https://meet.google.com/new"), 5);
        String link = null;
        try {
            for (int i = 0; i < 30 && link == null; i++) {
                Thread.sleep(700);
                final String url = osa("tell application \"Google Chrome\" to get URL of active tab of front window");
                final java.util.regex.Matcher mm = java.util.regex.Pattern.compile("^https://meet\\.google\\.com/[a-z]{3}-[a-z]{4}-[a-z]{3}").matcher(url);
                if (mm.find()) link = mm.group();
            }
        } catch (Exception e) {
            String m = String.valueOf(e.getMessage());
            if (m.contains("-1743") || m.toLowerCase().contains("not authori")) m = "vdos may not read Chrome yet: allow it in System Settings > Privacy & Security > Automation > vdos > Google Chrome";
            out.put("output", "Chrome opened Google Meet, but I could not read the link (" + m + ")."); out.put("exit", 1); return out;
        }
        if (link == null) { out.put("output", "Chrome opened Google Meet, but no meeting link appeared. Are you signed in to Google in Chrome?"); out.put("exit", 1); return out; }
        lastLink = link; lastLinkAt = System.currentTimeMillis();
        copy("Join my Google Meet: " + link);
        out.put("output", "Your new Google Meet: " + link + " (copied, and ready to send on WhatsApp)");
        return out;
    }
    static void copy(String text) {
        if (DRY) return;
        try { final Process pc = new ProcessBuilder("pbcopy").start(); pc.getOutputStream().write(text.getBytes(StandardCharsets.UTF_8)); pc.getOutputStream().close(); pc.waitFor(3, TimeUnit.SECONDS); } catch (Exception e) { /* copying is a convenience */ }
    }
    static final Set<String> NAMESKIP = Set.of("my", "to", "the", "on", "in", "via", "whatsapp", "please", "with", "send", "it", "link", "share", "and", "also",
        "a", "an", "google", "meet", "meeting", "new", "message", "create", "make", "start", "set", "up", "call", "video", "invite", "them", "her", "him");
    @SuppressWarnings("unchecked")
    static Map<String, Object> whatsapp(String who, String message) {
        final Map<String, Object> out = new LinkedHashMap<>(); out.put("exit", 0);
        if (message == null && lastLink == null) { out.put("output", "Which link? Say \"create a google meet\" first."); out.put("exit", 1); return out; }
        final Map<String, Object> book = contactsFile();
        final Map<String, Object> people = (Map<String, Object>) book.getOrDefault("people", new LinkedHashMap<>()), groups = (Map<String, Object>) book.getOrDefault("groups", new LinkedHashMap<>());
        final List<String> names = new ArrayList<>();
        String lo = " " + who.toLowerCase() + " ";                                               // the people follow the last "to" or "with"
        final int cut = Math.max(lo.lastIndexOf(" to "), lo.lastIndexOf(" with "));
        if (cut >= 0) lo = lo.substring(lo.indexOf(' ', cut + 1));
        for (String part : lo.trim().split("\\s*(?:,|&|\\+|\\band\\b)\\s*")) {
            final StringBuilder b = new StringBuilder();
            for (String w : part.trim().split("\\s+")) if (!w.isEmpty() && !NAMESKIP.contains(w)) b.append(b.length() > 0 ? " " : "").append(w);
            final String n = b.toString().trim(); if (n.isEmpty()) continue;
            final String g = n.equals("contacts") || n.equals("everyone") || n.equals("all") ? "default" : n;
            if (groups.containsKey(g)) names.addAll(strs(groups.get(g))); else if (!g.equals("default")) names.add(n);
        }
        if (names.isEmpty()) { out.put("output", "Who should get it? Name them (\"send it to Vishwak and Dharini\"), or make a group \"default\" in ~/.vdos/contacts.json."); out.put("exit", 1); return out; }
        final String msg = message != null ? message : "Join my Google Meet: " + lastLink;
        final List<String> missing = new ArrayList<>();
        synchronized (waQueue) {
            waQueue.clear();
            for (String n : names) { final String[] c = findContact(n, people); if (c == null) missing.add(n); else waQueue.addLast(new String[]{c[0], c[1], msg}); }
        }
        event("whatsapp: " + names.size() + " named, " + missing.size() + " without a number");
        if (!missing.isEmpty()) askNumber = new String[]{missing.get(0), msg};
        final boolean anyone; synchronized (waQueue) { anyone = !waQueue.isEmpty(); }
        if (!anyone) {
            copy(msg);
            if (!DRY) openWhatsApp(null);
            out.put("output", (DRY ? "(dry run) would open WhatsApp Web. " : "WhatsApp Web is open, and the message is on your clipboard. ")
                + "Search " + cap(missing.get(0)) + " there, press ⌘V, then Enter.\nOr type " + cap(missing.get(0)) + "'s number here once (like 98765 43210), and I'll open the chat directly from now on.");
            return out;
        }
        final Map<String, Object> first = whatsappNext();
        String o = String.valueOf(first.get("output"));
        if (!missing.isEmpty()) o += "\nNo WhatsApp number for " + cap(missing.get(0)) + " yet: type or say it and I'll open that chat too.";
        out.put("output", o); out.put("exit", first.get("exit"));
        return out;
    }
    static Map<String, Object> whatsappNext() {
        final Map<String, Object> out = new LinkedHashMap<>(); out.put("exit", 0);
        final boolean auto = autosend();
        final StringBuilder o = new StringBuilder();
        while (true) {
            final String[] c; final int left;
            synchronized (waQueue) { c = waQueue.pollFirst(); left = waQueue.size(); }
            if (c == null) { if (o.length() == 0) o.append("Nobody else is waiting for the link."); break; }
            final String url = "https://web.whatsapp.com/send?phone=" + c[1] + "&text=" + URLEncoder.encode(c[2], StandardCharsets.UTF_8).replace("+", "%20");
            if (o.length() > 0) o.append("\n");
            synchronized (recentSends) { recentSends.put(c[0].toLowerCase(), new Object[]{c[0], c[1], System.currentTimeMillis()}); }
            if (!DRY) saveRecentSends();
            if (DRY) { o.append("(dry run) would open ").append(c[0]).append(" (+").append(c[1]).append(")").append(auto ? " and press Send" : "").append(" with: ").append(c[2]); if (auto) continue; }
            else {
                openWhatsApp(url);
                String trouble = "";
                if (auto) {
                    final Map<String, Object> j = new LinkedHashMap<>(); j.put("kind", "send"); j.put("phone", c[1]); j.put("name", c[0]); j.put("text", c[2]);
                    final Map<String, Object> b = bridgeDo(j, 12_000, 30_000);     // the bridge gives up after 20 s with its reason
                    if (b != null && Boolean.TRUE.equals(b.get("ok"))) { o.append("Sent to ").append(c[0]).append(" on WhatsApp: ").append(c[2]); event("whatsapp: the bridge pressed Send for one person"); continue; }
                    trouble = b != null ? "the bridge could not press Send: " + b.get("reason") : pressSend();      // never press twice: System Events only if the bridge never took it
                    if (trouble == null) { o.append("Sent to ").append(c[0]).append(" on WhatsApp: ").append(c[2]); event("whatsapp: pressed Send for one person"); continue; }
                }
                if (auto) { o.append("I couldn't press Send for ").append(c[0]).append(". ").append(cap1(trouble)).append(".\nWhatsApp Web is open with the message typed: press Enter there."); out.put("exit", 1); }
                else o.append("WhatsApp Web is open for ").append(c[0]).append(" (+").append(c[1]).append(") with: ").append(c[2]).append("\nPress Enter in WhatsApp to send it.");
            }
            final String nextName; synchronized (waQueue) { nextName = waQueue.isEmpty() ? null : waQueue.peekFirst()[0]; }
            if (nextName != null) o.append(" Then say \"next\" for ").append(nextName).append(" (").append(left).append(" more).");
            break;
        }
        out.put("output", o.toString());
        return out;
    }
    /** one WhatsApp Web tab only (WhatsApp works in one tab): reuse it, close the extra ones, open a tab only if there is none.
     *  url null = just bring WhatsApp forward. The url holds only digits and encoded text, so it is safe inside the AppleScript line. */
    static void openWhatsApp(String url) {
        try { osa(whatsappScript(url)); }
        catch (Exception e) { run(List.of("open", "-a", "Google Chrome", url == null ? "https://web.whatsapp.com/" : url), 5); }
    }
    static String whatsappScript(String url) {
        final String go = url == null ? "" : "set URL of t to \"" + url + "\"\n";
        return String.join("\n",
            "tell application \"Google Chrome\"",
            "  set keep to missing value",
            "  repeat with w in windows",
            "    set n to count of tabs of w",
            "    repeat with i from n to 1 by -1",
            "      set t to tab i of w",
            "      if (URL of t) starts with \"https://web.whatsapp.com\" then",
            "        if keep is missing value then",
            "          set keep to t",
            "          " + go + "          set active tab index of w to i",
            "          set index of w to 1",
            "        else",
            "          close t",
            "        end if",
            "      end if",
            "    end repeat",
            "  end repeat",
            "  if keep is missing value then",
            "    if (count of windows) = 0 then make new window",
            "    tell window 1 to make new tab with properties {URL:\"" + (url == null ? "https://web.whatsapp.com/" : url) + "\"}",
            "  end if",
            "  activate",
            "end tell");
    }
    /** a message and its people: "send hi to manavmenon", "tell ravi i am late", "message priya see you at 5" -> {message, names} */
    static String[] parseMessage(String t) {
        String s = " " + t.trim().replaceAll("(?i)\\s+(?:on|in|via|through|over)\\s+whatsapp\\b", "").replaceAll("[?!.]+$", "") + " ";
        s = s.replaceFirst("(?i)^\\s*(?:can you |could you |please |pls )?(?:send|say|text|message|whatsapp|tell|write|ping)\\s+", " ");
        final int to = s.toLowerCase().lastIndexOf(" to ");
        String msg, who;
        if (to > 0) { msg = s.substring(0, to).trim(); who = s.substring(to + 4).trim(); }
        else { final String[] w = s.trim().split("\\s+"); if (w.length < 2) return null; who = w[0]; msg = String.join(" ", Arrays.copyOfRange(w, 1, w.length)); }
        if (msg.isEmpty() || who.isEmpty()) return null;
        msg = msg.replaceFirst("^(?i)(?:a message |the message |message )?(?:saying |that says |that )?", "");
        if (msg.isEmpty()) return null;
        return new String[]{Character.toUpperCase(msg.charAt(0)) + msg.substring(1), who};
    }
    /** what an offer will do, in words, so the owner sees who gets what before clicking Run */
    static String preview(List<String> argv) {
        if (argv.isEmpty()) return "";
        final String a = argv.size() > 1 ? argv.get(1) : "";
        switch (argv.get(0)) {
            case "vdos:whatsapp-message": { final String[] mw = parseMessage(a); return mw == null ? display(argv) : "WhatsApp " + peopleOf(mw[1]) + ": \u201c" + mw[0] + "\u201d" + (autosend() ? " (sends after Run)" : ""); }
            case "vdos:meet-share": return "new Google Meet, link on WhatsApp to " + peopleOf(a) + (autosend() ? " (sends after Run)" : "");
            case "vdos:whatsapp": return "meeting link on WhatsApp to " + peopleOf(a) + (autosend() ? " (sends after Run)" : "");
            case "vdos:meet-new": return "new Google Meet (link copied)";
            case "vdos:whatsapp-call": return "WhatsApp call to " + peopleOf(a);
            case "vdos:spotify-play": return "play \u201c" + a + "\u201d on Spotify";
            default: return display(argv);
        }
    }
    static String peopleOf(String who) {
        String lo = " " + who.toLowerCase() + " ";
        final int cut = Math.max(lo.lastIndexOf(" to "), lo.lastIndexOf(" with "));
        if (cut >= 0) lo = lo.substring(lo.indexOf(' ', cut + 1));
        final List<String> l = new ArrayList<>();
        for (String part : lo.trim().split("\\s*(?:,|&|\\+|\\band\\b)\\s*")) {
            final StringBuilder b = new StringBuilder();
            for (String w : part.trim().split("\\s+")) if (!w.isEmpty() && !NAMESKIP.contains(w)) b.append(b.length() > 0 ? " " : "").append(w);
            if (b.length() > 0) l.add(cap(b.toString()));
        }
        return l.isEmpty() ? "(nobody named)" : String.join(", ", l);
    }
    // ---- replies: the vdos bridge extension passes on replies from people vdos messaged; vdos tells the owner and asks reply or no reply.
    // Replies live only in memory here (never on disk, never sent to Claude); the log keeps who replied, never what.
    static final Map<String, Object[]> recentSends = new LinkedHashMap<>();              // name -> {display name, number, when}
    static final List<Map<String, Object>> inbox = new ArrayList<>();                     // {id, name, phone, text, at, state}
    static volatile String askReplyFor;                                                   // vdos asked "what should I reply"
    static volatile long lastStatePoll;                                                   // the app asks for /state every 2 s while it is open
    static volatile String lastHealth = "";
    /** what the log may keep of a request: never a reply's text, theirs or the owner's */
    static String logBody(String path, Map<String, Object> q) {
        if (path.equals("/wa-incoming") || path.equals("/reply")) return "(text not kept)";
        if (path.equals("/hear")) { final String t = String.valueOf(q.getOrDefault("text", "")).toLowerCase().trim();
            if (askReplyFor != null || t.matches("^(?:reply|respond|answer)\\b.*")) return "(reply not kept)"; }
        return json(q);
    }
    /** the app's buttons: answer one reply (text) or let it be (dismiss) */
    static Map<String, Object> replyById(String id, String words, boolean dismiss) {
        Map<String, Object> m = null;
        synchronized (inbox) { for (Map<String, Object> x : inbox) if (x.get("id").equals(id)) m = x; }
        final Map<String, Object> out = new LinkedHashMap<>(); out.put("tier", "modell"); out.put("who", "vdos");
        if (m == null) { out.put("kind", "cant"); out.put("text", "That reply is no longer here (vdos was restarted)."); return out; }
        if (!"new".equals(m.get("state"))) { out.put("kind", "answer"); out.put("text", "Already done: " + m.get("state") + "."); return out; }
        askReplyFor = null;
        if (dismiss) { m.put("state", "dismissed"); event("no reply to " + m.get("name")); out.put("kind", "answer"); out.put("text", "OK, no reply to " + m.get("name") + "."); return out; }
        final String w = words == null ? "" : words.trim();
        if (w.isEmpty()) { out.put("kind", "cant"); out.put("text", "Type what to reply."); return out; }
        final Map<String, Object> sent = macRun("whatsapp_send_message", json(Map.of("person", String.valueOf(m.get("name")).toLowerCase(), "text", Character.toUpperCase(w.charAt(0)) + w.substring(1))));
        m.put("state", "replied");
        out.put("kind", "command"); out.put("command", "reply to " + m.get("name")); out.put("auto", false); out.put("output", sent.get("output")); out.put("exit", sent.get("exit"));
        out.put("ran", "vdos:whatsapp-reply " + m.get("name"));
        return out;
    }
    static volatile String bridgeIdCache; static volatile long bridgeIdAt;
    @SuppressWarnings("unchecked")
    static String bridgeId() {
        if (System.currentTimeMillis() - bridgeIdAt > 30000) {
            bridgeIdAt = System.currentTimeMillis();
            try { bridgeIdCache = String.valueOf(((Map<String, Object>) parse(Files.readString(STATE.resolve("bridge.json")))).get("id")); } catch (Exception e) { bridgeIdCache = null; }
        }
        return bridgeIdCache;
    }
    static volatile long recentSendsAt;
    static void reloadRecentSends() {
        try {
            final long m = Files.getLastModifiedTime(STATE.resolve("recent-sends.json")).toMillis();
            if (m != recentSendsAt) { recentSendsAt = m; synchronized (recentSends) { recentSends.clear(); } loadRecentSends(); }
        } catch (Exception e) { /* none yet */ }
    }
    static List<String> watchNames() {
        reloadRecentSends();
        final List<String> l = new ArrayList<>();
        synchronized (recentSends) { for (Object[] v : recentSends.values()) if (System.currentTimeMillis() - (Long) v[2] < 24 * 3600_000L) l.add(String.valueOf(v[0])); }
        return l;
    }
    /** who vdos messaged (name, number, when; never what), kept so the watch list survives a restart */
    static void saveRecentSends() {
        try {
            final List<Object> l = new ArrayList<>();
            synchronized (recentSends) { for (Object[] v : recentSends.values()) l.add(List.of(String.valueOf(v[0]), String.valueOf(v[1]), (double) (Long) v[2])); }
            final Path f = STATE.resolve("recent-sends.json"); Files.writeString(f, json(l));
            try { Files.setPosixFilePermissions(f, PosixFilePermissions.fromString("rw-------")); } catch (Exception e) { /* not POSIX */ }
        } catch (Exception e) { /* best effort */ }
    }
    @SuppressWarnings("unchecked")
    static void loadRecentSends() {
        try {
            final Path f = STATE.resolve("recent-sends.json"); if (!Files.exists(f)) return;
            for (Object o : (List<Object>) parse(Files.readString(f))) { final List<Object> v = (List<Object>) o;
                recentSends.put(String.valueOf(v.get(0)).toLowerCase(), new Object[]{String.valueOf(v.get(0)), String.valueOf(v.get(1)), ((Double) v.get(2)).longValue()}); }
        } catch (Exception e) { /* start empty */ }
    }
    static List<String> watchPhones() {
        final List<String> l = new ArrayList<>();
        synchronized (recentSends) { for (Object[] v : recentSends.values()) if (System.currentTimeMillis() - (Long) v[2] < 24 * 3600_000L) l.add(String.valueOf(v[1])); }
        return l;
    }
    static Map<String, Object> incoming(String title, String text) {
        reloadRecentSends();
        final String t = title.toLowerCase().trim(), td = t.replaceAll("\\D", ""); Object[] who = null;
        synchronized (recentSends) {
            for (Object[] v : recentSends.values()) {
                final String n = String.valueOf(v[0]).toLowerCase(), ph = String.valueOf(v[1]);
                final boolean byNumber = td.length() >= 10 && ph.length() >= 10 && td.endsWith(ph.substring(ph.length() - 10));
                if (byNumber || t.equals(n) || t.startsWith(n + " ") || t.split("\\s+")[0].equals(n.split("\\s+")[0])) { who = v; break; }
            }
        }
        if (who == null || text == null || text.isBlank()) return Map.of("ok", false);
        final Map<String, Object> item = new LinkedHashMap<>();
        synchronized (inbox) {
            for (Map<String, Object> m : inbox) if (m.get("name").equals(who[0]) && m.get("text").equals(text)) return Map.of("ok", true, "seen", true);
            item.put("id", Long.toHexString(new SecureRandom().nextLong())); item.put("name", who[0]); item.put("phone", who[1]);
            item.put("text", text); item.put("at", System.currentTimeMillis()); item.put("state", "new");
            inbox.add(item); while (inbox.size() > 50) inbox.remove(0);
        }
        event("reply from " + who[0]);
        final String said = who[0] + " replied: " + text + ". Reply or no reply?";
        if (!DRY && System.currentTimeMillis() - lastStatePoll > 10_000) new Thread(() -> {
            try { new ProcessBuilder("osascript", "-e", "on run argv", "-e", "display notification (item 1 of argv) with title (item 2 of argv)", "-e", "end run",
                    text, "vdos: " + who0(item) + " replied").start().waitFor(5, TimeUnit.SECONDS); } catch (Exception e) { /* the notice is a convenience */ }
            try { new ProcessBuilder("say", said).start(); } catch (Exception e) { /* speaking too */ }
        }).start();
        return Map.of("ok", true);
    }
    // ---- jobs for the vdos bridge inside WhatsApp Web: press Send for the message vdos typed, or press the chat's call button. The bridge asks
    // /wa-job every 1.5 s; a job lives 40 s; the brain waits for /wa-job-done. This needs no Accessibility permission and no Chrome in front.
    static final Object JOBLOCK = new Object();
    static Map<String, Object> job, jobResult;
    /** give the bridge a job and wait for its report; null when the bridge never took it (not installed, or an old version) */
    static Map<String, Object> bridgeDo(Map<String, Object> j, long claimMs, long doneMs) {
        if (bridgeId() == null) return null;
        final String id = Long.toHexString(new SecureRandom().nextLong());
        j.put("id", id); j.put("at", System.currentTimeMillis());
        synchronized (JOBLOCK) { job = j; jobResult = null; }
        final long t0 = System.currentTimeMillis();
        while (true) {
            try { Thread.sleep(250); } catch (InterruptedException e) { synchronized (JOBLOCK) { job = null; } return null; }
            synchronized (JOBLOCK) {
                if (jobResult != null && id.equals(jobResult.get("id"))) { job = null; return jobResult; }
                final long el = System.currentTimeMillis() - t0; final boolean claimed = job != null && Boolean.TRUE.equals(job.get("claimed"));
                if (!claimed && el > claimMs) { job = null; return null; }
                if (el > doneMs) { job = null; return Map.of("id", id, "ok", false, "reason", "it did not finish in time"); }
            }
        }
    }
    static Map<String, Object> waJob() {
        synchronized (JOBLOCK) {
            if (job == null || System.currentTimeMillis() - (Long) job.get("at") > 40_000) return Map.of();
            job.put("claimed", true);
            final Map<String, Object> m = new LinkedHashMap<>(job); m.remove("claimed"); m.put("age", System.currentTimeMillis() - (Long) m.remove("at"));
            return Map.of("job", m);
        }
    }
    static Map<String, Object> waJobDone(Map<String, Object> q) {
        synchronized (JOBLOCK) { jobResult = new LinkedHashMap<>(q); }
        event("bridge job: " + (Boolean.TRUE.equals(q.get("ok")) ? "done" : "not done") + " (" + q.getOrDefault("how", q.getOrDefault("reason", "")) + ")"
            + (q.get("labels") == null ? "" : " buttons " + json(q.get("labels"))));
        return Map.of("ok", true);
    }
    /** "call manav menon": open his chat in WhatsApp Web and let the bridge press the call button (voice, or video) */
    @SuppressWarnings("unchecked")
    static Map<String, Object> whatsappCall(String who, boolean video) {
        final Map<String, Object> out = new LinkedHashMap<>(); out.put("exit", 0);
        final List<String> names = new ArrayList<>();
        for (String part : (who == null ? "" : who.toLowerCase()).trim().split("\\s*(?:,|&|\\+|\\band\\b)\\s*")) {
            final StringBuilder b = new StringBuilder();
            for (String w : part.trim().split("\\s+")) if (!w.isEmpty() && !NAMESKIP.contains(w) && !w.matches("call|calls|video|voice|ring|phone|dial")) b.append(b.length() > 0 ? " " : "").append(w);
            if (b.length() > 0) names.add(b.toString());
        }
        if (names.isEmpty()) { out.put("output", "Call whom? Say a name, like \"call Ravi\"."); out.put("exit", 1); return out; }
        final Map<String, Object> people = (Map<String, Object>) contactsFile().getOrDefault("people", new LinkedHashMap<>());
        final String[] c = findContact(names.get(0), people);
        final String also = names.size() > 1 ? "\n(One call at a time: this one is to " + cap(names.get(0)) + ".)" : "";
        if (c == null) { out.put("output", "I don't have a WhatsApp number for " + cap(names.get(0)) + ". Say \"save " + cap(names.get(0)) + " 98765 43210\", then ask again."); out.put("exit", 1); return out; }
        final String kind = video ? "video call" : "call";
        if (DRY) { out.put("output", "(dry run) would " + kind + " " + c[0] + " (+" + c[1] + ") on WhatsApp" + also); return out; }
        openWhatsApp("https://web.whatsapp.com/send?phone=" + c[1]);
        final Map<String, Object> j = new LinkedHashMap<>(); j.put("kind", "call"); j.put("phone", c[1]); j.put("name", c[0]); j.put("video", video);
        final Map<String, Object> b = bridgeDo(j, 12_000, 32_000);
        if (b != null && Boolean.TRUE.equals(b.get("ok"))) {
            event("call: the bridge pressed " + kind);
            out.put("output", "Calling " + c[0] + " on WhatsApp" + (video ? " (video)" : "") + ". If Chrome asks to use the microphone" + (video ? " or camera" : "") + ", click Allow." + also);
            return out;
        }
        final String why = b != null ? String.valueOf(b.get("reason")) : bridgeId() == null ? "the vdos bridge extension is not installed"
            : "the vdos bridge did not take it: reload it in chrome://extensions and refresh WhatsApp Web";
        event("call: not started (" + why + ")");
        out.put("output", "WhatsApp Web is open on " + c[0] + "'s chat. Press the " + (video ? "camera" : "phone") + " icon at the top to " + kind + " (" + why + ")." + also);
        out.put("exit", 1);
        return out;
    }
    static String who0(Map<String, Object> item) { return String.valueOf(item.get("name")); }
    static Map<String, Object> newestReply(String name) {
        synchronized (inbox) {
            for (int i = inbox.size() - 1; i >= 0; i--) { final Map<String, Object> m = inbox.get(i);
                if ("new".equals(m.get("state")) && (name == null || String.valueOf(m.get("name")).toLowerCase().split("\\s+")[0].equals(name.toLowerCase()))) return m; }
        }
        return null;
    }
    /** "any replies?", "reply <text>", "reply to nila <text>", "no reply" */
    static Map<String, Object> replyDialog(String text) {
        final String lo = text.toLowerCase().replaceAll("[?!.]+$", "").trim();
        final Map<String, Object> out = new LinkedHashMap<>(); out.put("tier", "modell"); out.put("who", "vdos");
        if (lo.matches("(?:any|did (?:anyone|anybody|someone)|who) (?:replies|reply|replied|answered|messages)(?: yet)?|check (?:my )?(?:replies|messages)|any new (?:replies|messages)|did \\w+ reply(?: yet)?")) {
            final List<String> lines = new ArrayList<>();
            synchronized (inbox) { for (Map<String, Object> m : inbox) if ("new".equals(m.get("state"))) lines.add(m.get("name") + " replied: \u201c" + m.get("text") + "\u201d"); }
            out.put("kind", "answer");
            out.put("text", lines.isEmpty() ? (bridgeId() == null || watchNames().isEmpty() ? "No replies yet." : "No replies yet from " + String.join(", ", watchNames()) + ".")
                : String.join("\n", lines) + "\nReply or no reply?");
            return out;
        }
        if (lo.matches("(?:no reply|don'?t reply|do not reply|ignore(?: it)?|leave it|no thanks|skip it)")) {
            final Map<String, Object> m = newestReply(null); askReplyFor = null;
            if (m == null) return null;
            m.put("state", "dismissed"); out.put("kind", "answer"); out.put("text", "OK, no reply to " + m.get("name") + "."); return out;
        }
        final String pending = askReplyFor; askReplyFor = null;
        final java.util.regex.Matcher mm = java.util.regex.Pattern.compile("(?i)^(?:reply|respond|answer)(?:\\s+(?:to|back to)\\s+(\\w+))?\\s*[:,]?\\s*(.*)$").matcher(text.trim());
        String to = null, words = null;
        if (mm.find()) { to = mm.group(1); words = mm.group(2).trim(); }
        else if (pending != null) { words = text.trim(); to = pending; }
        else return null;
        final Map<String, Object> m = newestReply(to);
        if (m == null) { if (pending != null) return null; out.put("kind", "answer"); out.put("text", to == null ? "There is no new reply to answer." : "No new reply from " + to + "."); return out; }
        if (words.isEmpty()) { askReplyFor = String.valueOf(m.get("name")).split("\\s+")[0]; out.put("kind", "answer"); out.put("text", "What should I reply to " + m.get("name") + "?"); return out; }
        final String msg = Character.toUpperCase(words.charAt(0)) + words.substring(1);
        final Map<String, Object> sent = macRun("whatsapp_send_message", json(Map.of("person", String.valueOf(m.get("name")).toLowerCase(), "text", msg)));
        m.put("state", "replied");
        out.put("kind", "command"); out.put("command", "reply to " + m.get("name")); out.put("auto", false); out.put("output", sent.get("output"));
        out.put("ran", "vdos:whatsapp-reply " + m.get("name"));
        return out;
    }
    /** the owner's choice in ~/.vdos/settings.json: "whatsapp_autosend": true lets vdos press Send after the owner clicked Run */
    @SuppressWarnings("unchecked")
    static boolean autosend() {
        try { final Path f = STATE.resolve("settings.json"); return Files.exists(f) && Boolean.TRUE.equals(((Map<String, Object>) parse(Files.readString(f))).get("whatsapp_autosend")); }
        catch (Exception e) { return false; }
    }
    /** wait for WhatsApp Web to open the chat, then press Return in it; null when pressed, otherwise why not */
    static String pressSend() {
        try {
            final String tab = "tell application \"Google Chrome\" to get URL of active tab of front window";
            boolean opened = false;
            for (int i = 0; i < 22 && !opened; i++) { Thread.sleep(700); final String u = osa(tab); opened = u.startsWith("https://web.whatsapp.com") && !u.contains("/send"); }
            Thread.sleep(opened ? 1800 : 1000);
            osa("tell application \"Google Chrome\" to activate");
            Thread.sleep(400);
            if (!osa(tab).startsWith("https://web.whatsapp.com")) return "WhatsApp was not the open tab, so I did not press Send";
            if (!osa("tell application \"System Events\" to get name of first application process whose frontmost is true").contains("Chrome")) return "Chrome was not in front, so I did not press Send";
            osa("tell application \"System Events\" to key code 36");      // Return, into WhatsApp's message box
            Thread.sleep(800);
            return null;
        } catch (Exception e) {
            final String m = String.valueOf(e.getMessage());
            if (m.contains("-1743")) return "vdos may not control System Events yet: System Settings > Privacy & Security > Automation > vdos > System Events";
            if (m.contains("-25211") || m.contains("-1719") || m.toLowerCase().contains("assistive") || m.toLowerCase().contains("not allowed to send keystrokes"))
                return "vdos may not press keys yet: turn on vdos in System Settings > Privacy & Security > Accessibility";
            return "could not press Send: " + m;
        }
    }
    /** {display name, number} from ~/.vdos/contacts.json first, then the Mac's Contacts (helper, local); null if none */
    static String[] findContact(String name, Map<String, Object> people) {
        for (Map.Entry<String, Object> e : people.entrySet()) {
            final String k = e.getKey().toLowerCase();
            if (k.equals(name) || k.split(" ")[0].equals(name)) { final String num = phone(String.valueOf(e.getValue())); if (num != null) return new String[]{cap(e.getKey()), num}; }
        }
        if (DRY || CONTACTS == null) return null;
        try {
            final Process pr = new ProcessBuilder(CONTACTS).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            pr.getOutputStream().write((name + "\n").getBytes(StandardCharsets.UTF_8)); pr.getOutputStream().close();
            if (!pr.waitFor(20, TimeUnit.SECONDS)) { pr.destroyForcibly(); return null; }
            final Object r = parse(new String(pr.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim());
            if (r instanceof List) for (Object o : (List<?>) r) {
                @SuppressWarnings("unchecked") final Map<String, Object> c = (Map<String, Object>) o;
                for (String ph : strs(c.get("phones"))) { final String num = phone(ph); if (num != null) return new String[]{String.valueOf(c.get("name")), num}; }
            }
        } catch (Exception e) { /* no contact */ }
        return null;
    }
    /** WhatsApp's form of a number: digits with the country code (India's 91 added to a 10-digit number) */
    static String phone(String raw) {
        final String d = raw.replaceAll("\\D", "");
        if (d.length() == 10 && "6789".indexOf(d.charAt(0)) >= 0) return "91" + d;
        if (d.length() == 11 && d.startsWith("0")) return "91" + d.substring(1);
        if (d.length() >= 11 && d.length() <= 15 && !d.startsWith("0")) return d;
        return null;
    }
    static String cap(String s) { final StringBuilder b = new StringBuilder(); for (String w : s.split(" ")) if (!w.isEmpty()) b.append(b.length() > 0 ? " " : "").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1)); return b.toString(); }
    @SuppressWarnings("unchecked")
    static Map<String, Object> contactsFile() {
        try { final Path f = STATE.resolve("contacts.json"); if (Files.exists(f)) return (Map<String, Object>) parse(Files.readString(f)); } catch (Exception e) { /* none */ }
        return new LinkedHashMap<>();
    }
    @SuppressWarnings("unchecked")
    static Map<String, Object> saveContact(String arg) {
        final Map<String, Object> out = new LinkedHashMap<>(); out.put("exit", 0);
        final java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\s*([^0-9+]+?)\\s*(\\+?[0-9][0-9 ()-]{7,})\\s*$").matcher(arg);
        final String num = m.find() ? phone(m.group(2)) : null;
        if (num == null) { out.put("output", "Say it like \"save Vishwak 98765 43210\"."); out.put("exit", 1); return out; }
        final String name = m.group(1).toLowerCase().replaceAll("\\bwhats\\s*app\\b", " ").replaceAll("\\b(save|number|as|is|of|contact|whatsapp|for|on|in|his|her|my)\\b", " ").replaceAll("\\s+", " ").trim();
        if (name.isEmpty()) { out.put("output", "Whose number is it?"); out.put("exit", 1); return out; }
        try {
            final Map<String, Object> c = contactsFile();
            final Map<String, Object> people = (Map<String, Object>) c.computeIfAbsent("people", k -> new LinkedHashMap<String, Object>());
            people.put(name, num);
            if (!DRY) {
                final Path f = STATE.resolve("contacts.json");
                Files.writeString(f, json(c));
                try { Files.setPosixFilePermissions(f, PosixFilePermissions.fromString("rw-------")); } catch (Exception e) { /* not POSIX */ }
            }
            out.put("output", (DRY ? "(dry run) would save " : "Saved ") + cap(name) + ": +" + num);
        } catch (Exception e) { out.put("output", "Could not save it: " + e.getMessage()); out.put("exit", 1); }
        return out;
    }

    // ---- play a song on Spotify: find the exact track, then ask Spotify to play it --------------------------------------------------
    // With a Spotify key (~/.vdos/spotify.json: client_id, client_secret, optional market) Spotify's own search finds the track. Without
    // one, Spotify is asked to play its best match for the search, and vdos checks that what plays matches the song. Otherwise Spotify
    // opens on the search, as before. Only a validated track link or a cleaned search ever goes into the fixed AppleScript line.
    static String spotifyToken; static long spotifyTokenUntil, spotifyApiOffUntil;
    @SuppressWarnings("unchecked")
    static Map<String, Object> spotifyPlay(String song) {
        final Map<String, Object> out = new LinkedHashMap<>(); final long t0 = System.nanoTime(); out.put("exit", 0);
        final String q = song.replaceAll("[^\\p{L}\\p{N} '&,.-]", " ").replaceAll("\\s+", " ").trim();
        if (q.isEmpty()) { out.put("output", "Which song?"); out.put("exit", 1); return out; }
        final String plus = URLEncoder.encode(q, StandardCharsets.UTF_8);
        String note = "";
        try {
            String uri = null, label = null, how = null;
            final Path keys = STATE.resolve("spotify.json");
            // 1. Spotify's own search (a key in ~/.vdos/spotify.json; Spotify asks for Premium on the app owner's account)
            if (Files.exists(keys) && System.currentTimeMillis() > spotifyApiOffUntil) {
                try {
                    final Map<String, Object> k = (Map<String, Object>) parse(Files.readString(keys));
                    final String tok = spotifyTokenFor(String.valueOf(k.get("client_id")), String.valueOf(k.get("client_secret")));
                    final Map<String, Object> r = httpJson("GET", "https://api.spotify.com/v1/search?type=track&limit=1&market=" + k.getOrDefault("market", "IN") + "&q=" + plus, "Bearer " + tok, null);
                    final List<Object> items = (List<Object>) ((Map<String, Object>) r.get("tracks")).get("items");
                    if (!items.isEmpty()) {
                        final Map<String, Object> t = (Map<String, Object>) items.get(0);
                        uri = String.valueOf(t.get("uri")); how = "Spotify's search";
                        label = t.get("name") + " by " + ((Map<String, Object>) ((List<Object>) t.get("artists")).get(0)).get("name");
                    }
                } catch (IOException e) {
                    if (String.valueOf(e.getMessage()).contains("403")) { spotifyApiOffUntil = System.currentTimeMillis() + 6 * 3600_000L; note = " Spotify's own search needs Premium on your account."; }
                }
            }
            // 2. free: Apple's song search names the track, ListenBrainz gives its Spotify link; kept only if the title matches the words said
            if (uri == null) {
                final String[] f = freeLookup(q);
                if (f != null) { uri = f[0]; label = f[1]; how = "Apple's song search + ListenBrainz"; }
            }
            if (uri != null && uri.matches("spotify:track:[A-Za-z0-9]{22}")) {
                if (DRY) { out.put("output", "(dry run) would play " + label + " (" + uri + ", " + how + ")"); out.put("link", "https://open.spotify.com/track/" + uri.substring("spotify:track:".length())); return out; }
                osa("tell application \"Spotify\" to play track \"" + uri + "\"");
                out.put("output", "Playing " + label + " on Spotify (found by " + how + ")");
                out.put("link", "https://open.spotify.com/track/" + uri.substring("spotify:track:".length()));
            } else {
                if (!DRY) run(List.of("open", "spotify:search:" + plus), 5);
                out.put("output", "Spotify is open on '" + q + "': tap play. I could not find this exact song to start it myself." + note);
            }
        } catch (Exception e) {
            String m = String.valueOf(e.getMessage());
            if (m.contains("-1743") || m.toLowerCase().contains("not authori")) m = "vdos may not control Spotify yet. Allow it in System Settings > Privacy & Security > Automation > vdos > Spotify";
            if (!DRY) run(List.of("open", "spotify:search:" + plus), 5);
            out.put("output", "Could not start the song (" + m + "). Spotify is open on '" + q + "'."); out.put("exit", 1);
        }
        out.put("ms", (System.nanoTime() - t0) / 1_000_000);
        return out;
    }
    static final Set<String> SONGWORDS_SKIP = Set.of("song", "songs", "by", "the", "a", "from", "track", "music");
    static List<String> words(String s) {
        final List<String> l = new ArrayList<>();
        for (String w : s.toLowerCase().replaceAll("\\(.*?\\)|\\[.*?\\]", " ").replaceAll("[^\\p{L}\\p{N} ]", " ").trim().split("\\s+")) if (!w.isEmpty()) l.add(w);
        return l;
    }
    /** {spotify uri, "title by artist"} or null. Strict: every word of the title was said, and every word said is in the title or artist. */
    @SuppressWarnings("unchecked")
    static String[] freeLookup(String q) {
        try {
            final List<String> said = words(q); said.removeIf(SONGWORDS_SKIP::contains);
            final Map<String, Object> r = httpJson("GET", "https://itunes.apple.com/search?entity=song&limit=3&country=IN&term=" + URLEncoder.encode(q, StandardCharsets.UTF_8), null, null);
            for (Object o : (List<Object>) r.get("results")) {
                final Map<String, Object> t = (Map<String, Object>) o;
                final String title = String.valueOf(t.get("trackName")), artist = String.valueOf(t.get("artistName")), album = String.valueOf(t.getOrDefault("collectionName", ""));
                final List<String> tw = words(title), both = words(title + " " + artist);
                if (tw.isEmpty() || !said.containsAll(tw) || !both.containsAll(said)) continue;
                final String clean = title.replaceAll("\\s*[\\(\\[].*?[\\)\\]]", "").trim(), first = artist.split("\\s*(?:,|&| x | feat\\.? )\\s*")[0].trim();
                for (String[] v : new String[][]{{artist, album, title}, {first, album.replaceAll("\\s*[\\(\\[].*?[\\)\\]]", "").trim(), clean}, {first, "", clean}}) {
                    final Object lb = httpAny("https://labs.api.listenbrainz.org/spotify-id-from-metadata/json?artist_name=" + URLEncoder.encode(v[0], StandardCharsets.UTF_8)
                        + "&release_name=" + URLEncoder.encode(v[1], StandardCharsets.UTF_8) + "&track_name=" + URLEncoder.encode(v[2], StandardCharsets.UTF_8));
                    if (lb instanceof List && !((List<Object>) lb).isEmpty()) {
                        final List<String> ids = strs(((Map<String, Object>) ((List<Object>) lb).get(0)).get("spotify_track_ids"));
                        if (!ids.isEmpty()) return new String[]{"spotify:track:" + ids.get(0), clean + " by " + artist};
                    }
                }
            }
        } catch (Exception e) { /* the free lookup is best effort */ }
        return null;
    }
    static Object httpAny(String url) throws IOException {
        final HttpURLConnection con = (HttpURLConnection) URI.create(url).toURL().openConnection();
        con.setConnectTimeout(5000); con.setReadTimeout(8000); con.setRequestProperty("User-Agent", "vdos/0.1 (local music helper)");
        if (con.getResponseCode() >= 400) throw new IOException("answered " + con.getResponseCode());
        return parse(new String(con.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
    }
    static synchronized String spotifyTokenFor(String id, String secret) throws IOException {
        if (spotifyToken != null && System.currentTimeMillis() < spotifyTokenUntil) return spotifyToken;
        final String basic = java.util.Base64.getEncoder().encodeToString((id + ":" + secret).getBytes(StandardCharsets.UTF_8));
        final Map<String, Object> r = httpJson("POST", "https://accounts.spotify.com/api/token", "Basic " + basic, "grant_type=client_credentials");
        spotifyToken = String.valueOf(r.get("access_token"));
        spotifyTokenUntil = System.currentTimeMillis() + 1000L * (((Number) r.getOrDefault("expires_in", 3600.0)).longValue() - 60);
        return spotifyToken;
    }
    @SuppressWarnings("unchecked")
    static Map<String, Object> httpJson(String method, String url, String auth, String form) throws IOException {
        final HttpURLConnection con = (HttpURLConnection) URI.create(url).toURL().openConnection();
        con.setRequestMethod(method); con.setConnectTimeout(5000); con.setReadTimeout(8000); con.setRequestProperty("User-Agent", "vdos/0.1 (local music helper)");
        if (auth != null) con.setRequestProperty("Authorization", auth);
        if (form != null) {
            con.setDoOutput(true); con.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            try (OutputStream os = con.getOutputStream()) { os.write(form.getBytes(StandardCharsets.UTF_8)); }
        }
        if (con.getResponseCode() >= 400) throw new IOException("Spotify answered " + con.getResponseCode());
        return (Map<String, Object>) parse(new String(con.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
    }
    /** one fixed AppleScript line through osascript (argv, no shell); its output, or an exception with its error */
    static String osa(String script) throws IOException, InterruptedException {
        final Process pr = new ProcessBuilder("osascript", "-e", script).redirectErrorStream(true).start();
        if (!pr.waitFor(12, TimeUnit.SECONDS)) { pr.destroyForcibly(); throw new IOException("Spotify did not answer"); }
        final String o = new String(pr.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        if (pr.exitValue() != 0) throw new IOException(o);
        return o;
    }
    static Map<String, Object> run(List<String> argv, int maxLines) {
        final Map<String, Object> out = new LinkedHashMap<>(); final long t0 = System.nanoTime();
        if (!argv.isEmpty() && argv.get(0).equals("vdos:spotify-play")) return macRun("spotify_play_song", json(Map.of("song", argv.size() > 1 ? argv.get(1) : "")));
        if (!argv.isEmpty() && argv.get(0).startsWith("vdos:")) {
            final String arg = argv.size() > 1 ? argv.get(1) : "";
            switch (argv.get(0)) {
                case "vdos:meet-new": return macRun("meet_new", "{}");
                case "vdos:meet-share": return macRun("meet_share", json(Map.of("person", arg)));
                case "vdos:whatsapp": { final String l = lastMeet(); if (l == null) { final Map<String, Object> e = new LinkedHashMap<>(); e.put("output", "Which link? Say \"create a google meet\" first."); e.put("exit", 1); return e; }
                    return macRun("whatsapp_send_message", json(Map.of("person", arg, "text", l))); }
                case "vdos:whatsapp-message": { final String[] mw = parseMessage(arg); if (mw == null) { final Map<String, Object> e = new LinkedHashMap<>(); e.put("output", "Say it like \"send hi to Ravi\"."); e.put("exit", 1); return e; }
                    return macRun("whatsapp_send_message", json(Map.of("person", mw[1], "text", mw[0]))); }
                case "vdos:whatsapp-next": { final Map<String, Object> e = new LinkedHashMap<>(); e.put("output", "Everyone named got it in one go."); e.put("exit", 0); return e; }
                case "vdos:whatsapp-open": return macRun("whatsapp_open", "{}");
                case "vdos:whatsapp-call": return macRun("whatsapp_call", json(Map.of("person", arg, "video", arg.toLowerCase().matches(".*\\bvideo\\b.*"))));
                case "vdos:save-contact": { final java.util.regex.Matcher sc = java.util.regex.Pattern.compile("^\\s*([^0-9+]+?)\\s*(\\+?[0-9][0-9 ()-]{7,})\\s*$").matcher(arg);
                    if (!sc.find()) { final Map<String, Object> e = new LinkedHashMap<>(); e.put("output", "Say it like \"save Ravi 98765 43210\"."); e.put("exit", 1); return e; }
                    return macRun("save_contact", json(Map.of("name", sc.group(1), "number", sc.group(2)))); }
                default: break;
            }
        }
        if (DRY) { out.put("output", "(dry run, nothing ran) " + display(argv)); out.put("exit", 0); out.put("ms", 0); return out; }
        try {
            final ProcessBuilder pb = new ProcessBuilder(argv).directory(root.toFile()).redirectErrorStream(true);
            final Map<String, String> env = pb.environment();
            env.clear();
            env.put("PATH", "/usr/bin:/bin:/usr/sbin:/sbin:/opt/homebrew/bin:/usr/local/bin"); env.put("HOME", System.getProperty("user.home"));
            env.put("USER", System.getProperty("user.name")); env.put("LANG", "en_US.UTF-8"); env.put("TERM", "dumb"); env.put("NO_COLOR", "1");
            env.put("GIT_PAGER", "cat"); env.put("PAGER", "cat");
            final Process pr = pb.start(); pr.getOutputStream().close();
            final ByteArrayOutputStream buf = new ByteArrayOutputStream();
            final Thread rd = new Thread(() -> {
                try (InputStream in = pr.getInputStream()) { final byte[] b = new byte[8192]; int n; while ((n = in.read(b)) > 0) if (buf.size() < 65536) buf.write(b, 0, n); }
                catch (IOException e) { /* the process ended */ }
            });
            rd.start();
            final boolean done = pr.waitFor(15, TimeUnit.SECONDS);
            if (!done) pr.destroyForcibly();
            rd.join(1000);
            final String[] ls = buf.toString(StandardCharsets.UTF_8).split("\n", -1);
            final StringBuilder b = new StringBuilder(); int n = 0;
            for (String l : ls) { if (n++ >= maxLines) { b.append("… ").append(ls.length - maxLines).append(" more lines\n"); break; } b.append(l).append('\n'); }
            String s = b.toString().stripTrailing(); if (s.length() > 6000) s = s.substring(0, 6000) + "…";
            out.put("output", s + (done ? "" : "\n(stopped after 15 s)")); out.put("exit", done ? pr.exitValue() : -1);
        } catch (Exception e) { out.put("output", "could not run: " + e.getMessage()); out.put("exit", -1); }
        out.put("ms", (System.nanoTime() - t0) / 1_000_000);
        return out;
    }
    static String display(List<String> argv) {
        final StringBuilder b = new StringBuilder();
        for (String s : argv) { if (b.length() > 0) b.append(' '); b.append(s.matches("[A-Za-z0-9_./:=+,%-]+") ? s : "'" + s.replace("'", "'\\''") + "'"); }
        return b.toString();
    }
    static String clean(String s) { s = s.toLowerCase().replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim(); return s.isEmpty() ? "new command" : s.length() > 40 ? s.substring(0, 40) : s; }
    static double round(double x) { return Math.round(x * 1000) / 1000.0; }

    // ---- the teacher ------------------------------------------------------------------------------------------------------------------
    @SuppressWarnings("unchecked")
    static Map<String, Object> askTeacher(String text, List<String> rejected) {
        try {
            final Map<String, Object> q = new LinkedHashMap<>(); q.put("request", text); q.put("rejected", rejected);
            final List<Object> b = new ArrayList<>();
            synchronized (LOCK) {
                for (Map<String, Object> c : book) { final Map<String, Object> x = new LinkedHashMap<>(); x.put("name", c.get("name")); x.put("argv", c.get("argv")); x.put("risk", c.get("risk")); x.put("say", c.get("say")); b.add(x); }
            }
            q.put("book", b);
            final HttpURLConnection con = (HttpURLConnection) URI.create(TEACHER + "/ask").toURL().openConnection();
            con.setRequestMethod("POST"); con.setDoOutput(true); con.setConnectTimeout(2000); con.setReadTimeout(150000);
            con.setRequestProperty("Content-Type", "application/json"); con.setRequestProperty("X-VDOS-Token", TOKEN);
            try (OutputStream os = con.getOutputStream()) { os.write(json(q).getBytes(StandardCharsets.UTF_8)); }
            return (Map<String, Object>) parse(new String(con.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        } catch (Exception e) {
            final Map<String, Object> m = new LinkedHashMap<>(); m.put("kind", "cant"); m.put("text", "The teacher is not running."); m.put("by", "none");
            return m;
        }
    }
    static volatile Object teacherCache; static volatile long teacherAt;
    static Object teacherStatus() {
        if (System.currentTimeMillis() - teacherAt < 5000 && teacherCache != null) return teacherCache;
        Object r;
        try {
            final HttpURLConnection con = (HttpURLConnection) URI.create(TEACHER + "/status").toURL().openConnection();
            con.setConnectTimeout(700); con.setReadTimeout(1500); con.setRequestProperty("X-VDOS-Token", TOKEN);
            r = parse(new String(con.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        } catch (Exception e) { r = Map.of("mode", "offline"); }
        teacherCache = r; teacherAt = System.currentTimeMillis();
        return r;
    }

    // ---- state ------------------------------------------------------------------------------------------------------------------------
    // A new WhatsApp reply waits while a request is being worked out or a plan waits for the owner's yes (made in the last 90 s), and for 3 s
    // after either: then "Nila replied ..." never talks over "Send “Hi” to Manav Menon?" (the owner, 1 Dec 2026: "send and nila is coming
    // with the prompt"). It is not lost: the app shows it on its next look, once the plan is answered.
    static final java.util.concurrent.atomic.AtomicInteger working = new java.util.concurrent.atomic.AtomicInteger();
    static volatile long settledAt;
    static boolean planWaiting() {
        final long now = System.currentTimeMillis();
        if (working.get() > 0 || now - settledAt < 3000) return true;
        for (Pending2 g : gpending.values()) if (now - g.at < 90_000) return true;
        for (Pending p : pending.values()) if (now - p.at < 90_000) return true;
        return false;
    }
    static Map<String, Object> state() {
        final Map<String, Object> s = new LinkedHashMap<>();
        synchronized (LOCK) {
            final List<Object> cs = new ArrayList<>();
            for (Map<String, Object> c : book) {
                final String n = (String) c.get("name"); final int o = eyes.names.indexOf(n);
                final Map<String, Object> x = new LinkedHashMap<>();
                x.put("name", n); x.put("argv", display(strs(c.get("argv")))); x.put("risk", risk(strs(c.get("argv")), String.valueOf(c.get("risk"))));
                x.put("lessons", o < 0 ? 0 : eyes.seen.get(o)); x.put("stage", stage(n)); x.put("streak", streak.getOrDefault(n, 0)); x.put("graduate", GRADUATE);
                x.put("allnet_trust", round(trust(trustA, n))); x.put("modell_trust", round(trust(trustL, n)));
                x.put("lead", trust(trustA, n) > trust(trustL, n) ? "All Net" : "Model L"); x.put("by", c.getOrDefault("by", "book"));
                cs.add(x);
            }
            s.put("commands", cs);
            s.put("tau", round(TAU)); s.put("seed_check", seedCheck); s.put("tau_note", tauNote);
        }
        int cl = 0, n = 0; synchronized (recent) { for (String r : recent.values()) { n++; if (r.equals("claude")) cl++; } }
        s.put("claude_recent", cl); s.put("recent", n);
        s.put("teacher", teacherStatus());
        final List<Object> rs = new ArrayList<>(); final boolean hold = planWaiting(); int held = 0;
        synchronized (inbox) { for (Map<String, Object> m : inbox) if (System.currentTimeMillis() - (Long) m.get("at") < 24 * 3600_000L) {
            if (hold && "new".equals(m.get("state"))) { held++; continue; }                  // waits until the plan on screen is answered
            final Map<String, Object> x = new LinkedHashMap<>(); for (String k : List.of("id", "name", "text", "state")) x.put(k, m.get(k)); rs.add(x); } }
        s.put("replies", rs); if (held > 0) s.put("replies_held", held);
        return s;
    }
    static void saveSoon() { saver.submit(() -> { try { save(); } catch (Exception e) { e.printStackTrace(); } }); }
    static void save() throws IOException {
        synchronized (LOCK) {
            eyes.save(STATE.resolve("eyes.bin").toFile());
            final Map<String, Object> m = new LinkedHashMap<>();
            m.put("trustA", counts(trustA)); m.put("trustL", counts(trustL)); m.put("streak", new LinkedHashMap<>(streak)); m.put("grad", new ArrayList<>(grad));
            m.put("tau", TAU); m.put("seed_check", seedCheck); m.put("tau_note", tauNote);
            Files.writeString(STATE.resolve("brain.json"), json(m));
        }
    }
    static Map<String, Object> counts(Map<String, int[]> m) { final Map<String, Object> o = new LinkedHashMap<>(); for (Map.Entry<String, int[]> e : m.entrySet()) o.put(e.getKey(), List.of(e.getValue()[0], e.getValue()[1])); return o; }
    @SuppressWarnings("unchecked")
    static void loadBrain(Path p) throws IOException {
        final Map<String, Object> m = (Map<String, Object>) parse(Files.readString(p));
        for (String side : new String[]{"trustA", "trustL"}) {
            final Map<String, int[]> into = side.equals("trustA") ? trustA : trustL;
            for (Map.Entry<String, Object> e : ((Map<String, Object>) m.getOrDefault(side, Map.of())).entrySet()) { final List<Object> v = (List<Object>) e.getValue(); into.put(e.getKey(), new int[]{((Double) v.get(0)).intValue(), ((Double) v.get(1)).intValue()}); }
        }
        for (Map.Entry<String, Object> e : ((Map<String, Object>) m.getOrDefault("streak", Map.of())).entrySet()) streak.put(e.getKey(), ((Double) e.getValue()).intValue());
        grad.addAll(strs(m.get("grad")));
        TAU = m.get("tau") instanceof Double ? (Double) m.get("tau") : TAU;
        seedCheck = String.valueOf(m.getOrDefault("seed_check", "")); tauNote = String.valueOf(m.getOrDefault("tau_note", ""));
    }
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> loadBook(Path p) throws IOException {
        final Map<String, Object> m = (Map<String, Object>) parse(Files.readString(p));
        final List<Map<String, Object>> l = new ArrayList<>(); for (Object x : (List<Object>) m.get("commands")) l.add((Map<String, Object>) x);
        return l;
    }
    static void saveBook() throws IOException { final Map<String, Object> m = new LinkedHashMap<>(); m.put("commands", book); Files.writeString(bookPath, json(m)); }
    static Map<String, Object> cmd(String name) { for (Map<String, Object> c : book) if (name != null && name.equals(c.get("name"))) return c; return null; }
    @SuppressWarnings("unchecked")
    static List<String> strs(Object o) { final List<String> l = new ArrayList<>(); if (o instanceof List) for (Object x : (List<Object>) o) l.add(String.valueOf(x)); return l; }

    // ---- HTTP -------------------------------------------------------------------------------------------------------------------------
    @SuppressWarnings("unchecked")
    static void handle(HttpExchange ex) throws IOException {
        try {
            final String path = ex.getRequestURI().getPath();
            final boolean bridge = path.startsWith("/wa-") && bridgeId() != null && ("chrome-extension://" + bridgeId()).equals(ex.getRequestHeaders().getFirst("Origin"));
            if (!bridge && !TOKEN.equals(ex.getRequestHeaders().getFirst("X-VDOS-Token"))) { send(ex, 403, Map.of("error", "token")); return; }
            Map<String, Object> q = new HashMap<>();
            if ("POST".equals(ex.getRequestMethod())) { final String b = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8); if (!b.isBlank()) q = (Map<String, Object>) parse(b); }
            if ("/state".equals(path)) lastStatePoll = System.currentTimeMillis();
            else if (!"/wa-watch".equals(path) && !"/wa-health".equals(path) && !"/wa-job".equals(path) && !"/wa-job-done".equals(path)) event(path + " " + logBody(path, q));
            final Object r;
            final boolean work = Set.of("/hear", "/confirm", "/pick", "/wrong", "/reply").contains(path);
            if (work) working.incrementAndGet();
            try { switch (path) {
                case "/state": r = state(); break;
                case "/hear": CONTEXT.set(String.valueOf(q.getOrDefault("context", ""))); CONTEXT_FILES.set(strs(q.get("files")));
                    try { r = hear(String.valueOf(q.getOrDefault("text", ""))); } finally { CONTEXT.set(""); CONTEXT_FILES.set(new ArrayList<>()); } break;
                case "/confirm": r = confirm(String.valueOf(q.get("id")), Boolean.TRUE.equals(q.get("yes"))); break;
                case "/pick": r = pick(String.valueOf(q.get("id")), ((Number) q.getOrDefault("n", 0)).intValue()); break;
                case "/wrong": r = wrongAfterRun(String.valueOf(q.get("id"))); break;
                case "/teach": r = teach(String.valueOf(q.get("text")), String.valueOf(q.get("command"))); break;
                case "/wa-watch": r = Map.of("names", watchNames(), "phones", watchPhones()); break;
                case "/wa-incoming": r = incoming(String.valueOf(q.get("title")), String.valueOf(q.get("text"))); break;
                case "/wa-health": { final String h = json(q); if (!h.equals(lastHealth)) { lastHealth = h; event("bridge sees " + h); } r = Map.of("ok", true); break; }
                case "/reply": r = replyById(String.valueOf(q.get("id")), q.get("text") == null ? null : String.valueOf(q.get("text")), Boolean.TRUE.equals(q.get("dismiss"))); break;
                case "/gram-forget": r = gramForget(String.valueOf(q.get("prim")), String.valueOf(q.get("keep"))); break;
                case "/gram-teach": { gLearn(String.valueOf(q.get("clause")), String.valueOf(q.get("prim"))); saveGram(); r = Map.of("ok", true); break; }
                case "/quit": send(ex, 200, Map.of("ok", true)); save(); System.exit(0); return;
                default: send(ex, 404, Map.of("error", "no such path")); return;
            } } finally { if (work) { working.decrementAndGet(); settledAt = System.currentTimeMillis(); } }
            send(ex, 200, r);
        } catch (Exception e) {
            e.printStackTrace();
            send(ex, 500, Map.of("error", e.getClass().getSimpleName() + ": " + e.getMessage()));
        }
    }
    /** what was asked of the brain and when: kept on this Mac only (~/.vdos/events.log) */
    static synchronized void event(String line) {
        try { Files.writeString(STATE.resolve("events.log"), java.time.LocalTime.now().withNano(0) + " " + line + "\n", StandardCharsets.UTF_8,
            java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND); } catch (IOException e) { /* the log is optional */ }
    }
    static void send(HttpExchange ex, int code, Object o) throws IOException {
        final byte[] b = json(o).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(code, b.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(b); }
    }

    // ---- JSON -------------------------------------------------------------------------------------------------------------------------
    static Object parse(String s) { return new JP(s).value(); }
    static final class JP {
        final String s; int i;
        JP(String s) { this.s = s; }
        void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }
        Object value() {
            ws(); final char c = s.charAt(i);
            if (c == '{') {
                i++; final Map<String, Object> m = new LinkedHashMap<>(); ws();
                if (s.charAt(i) == '}') { i++; return m; }
                while (true) { ws(); final String k = str(); ws(); i++; m.put(k, value()); ws(); if (s.charAt(i++) == '}') return m; }
            }
            if (c == '[') {
                i++; final List<Object> l = new ArrayList<>(); ws();
                if (s.charAt(i) == ']') { i++; return l; }
                while (true) { l.add(value()); ws(); if (s.charAt(i++) == ']') return l; }
            }
            if (c == '"') return str();
            if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
            if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
            if (s.startsWith("null", i)) { i += 4; return null; }
            final int j = i; while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            return Double.parseDouble(s.substring(j, i));
        }
        String str() {
            final StringBuilder b = new StringBuilder(); i++;
            while (true) {
                final char c = s.charAt(i++);
                if (c == '"') return b.toString();
                if (c != '\\') { b.append(c); continue; }
                final char e = s.charAt(i++);
                switch (e) {
                    case 'n': b.append('\n'); break; case 't': b.append('\t'); break; case 'r': b.append('\r'); break;
                    case 'b': b.append('\b'); break; case 'f': b.append('\f'); break;
                    case 'u': b.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; break;
                    default: b.append(e);
                }
            }
        }
    }
    static String json(Object o) {
        if (o == null) return "null";
        if (o instanceof String) {
            final StringBuilder b = new StringBuilder("\"");
            for (char c : ((String) o).toCharArray()) {
                switch (c) {
                    case '"': b.append("\\\""); break; case '\\': b.append("\\\\"); break; case '\n': b.append("\\n"); break;
                    case '\r': b.append("\\r"); break; case '\t': b.append("\\t"); break;
                    default: if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c);
                }
            }
            return b.append('"').toString();
        }
        if (o instanceof Map) {
            final StringBuilder b = new StringBuilder("{"); boolean f = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) { if (!f) b.append(','); f = false; b.append(json(String.valueOf(e.getKey()))).append(':').append(json(e.getValue())); }
            return b.append('}').toString();
        }
        if (o instanceof Collection) {
            final StringBuilder b = new StringBuilder("["); boolean f = true;
            for (Object x : (Collection<?>) o) { if (!f) b.append(','); f = false; b.append(json(x)); }
            return b.append(']').toString();
        }
        if (o instanceof int[]) { final List<Object> l = new ArrayList<>(); for (int x : (int[]) o) l.add(x); return json(l); }
        if (o instanceof Double || o instanceof Float) {
            final double d = ((Number) o).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) return "null";
            if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
            return String.valueOf(d);
        }
        return String.valueOf(o);
    }
}
