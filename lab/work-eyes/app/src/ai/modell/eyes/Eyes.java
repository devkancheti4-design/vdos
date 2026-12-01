package ai.modell.eyes;

import java.util.ArrayList;
import java.util.List;

/**
 * Eyes that learn what you name: snap a photo, give it a name, and later it tells you what it sees. Learning never stops and never
 * overwrites: each name has its own small brains, and a new name adds new ones.
 *
 * For every name:
 *   - 8 All Nets, one per gene: each observes one gene of the DNA (Dna.java) and says how much it looks like this name's.
 *   - a reader of Model L's knowledge: Model L reads the DNA gene by gene (8 looks, 1,920 numbers each); the reader learns which of
 *     Model L's changes belong to this name.
 *   - its own judge All Net: it sees Model L's knowledge gene by gene (what this name's reader finds in each of Model L's 8 looks) and
 *     what the name's 8 gene All Nets say, each against the best other name, and gives this name's final call. One All Net per name, so
 *     adding names never crowds a shared brain (one shared judge held about 40 names, then fell). Model L gives knowledge; the All Nets
 *     decide.
 * find() looks for one name anywhere in a picture: the name's gene All Nets screen many squares fast, Model L and the judges confirm.
 * Every lesson's DNA and Model L knowledge are kept, so each new lesson also rehearses a few earlier ones (balanced: the name being taught,
 * and others). Nothing about a photo is kept but these numbers.
 */
final class Eyes {
    static final int GENES = Dna.GENES, LOOK = 1920, KNOW = GENES * LOOK, LR = 3146;
    final ModelL ml;
    final List<String> names = new ArrayList<>();
    final List<AllNet[]> genes = new ArrayList<>();
    final List<float[]> readers = new ArrayList<>();
    final List<AllNet> judges = new ArrayList<>();
    final List<Snap> snaps = new ArrayList<>();
    final List<Integer> seen = new ArrayList<>();                       // lessons per name
    private final int[] rng = {20261128};
    int rounds = 24;

    static final class Snap { final int who; final float[] dna, know; Snap(int w, float[] d, float[] k) { who = w; dna = d; know = k; } }
    static final class Answer { int who = -1; String name; double conf, sim; boolean nothing = true; int[] top; double[] score; double[] genes, model; }
    /** what everything it was taught is NOT: the corners around each taught thing, and anything you mark "not it". Never shown as a name. */
    static final String NOTHING = "·nothing";
    static float tau = 0.85f;                                           // COIL-100, 30 known: keeps 91% of right answers, rejects 94% of never-taught things                                           // how much like a name's own lessons a view must look (Model L's knowledge)
    boolean hidden(int o) { return names.get(o).startsWith("·"); }
    /** Model L's recognition: how close this view's knowledge is to the nearest lesson of name o (cosine over the 8 looks, -1..1) */
    double sim(float[] know, int o) {
        double best = -1;
        for (Snap s : snaps) if (s.who == o) { double d = 0; for (int i = 0; i < KNOW; i++) d += know[i] * s.know[i]; best = Math.max(best, d / GENES); }
        return best;
    }
    /** a teach frame: the middle square is the named thing; one corner (they take turns) is what it is not */
    int corner;
    void teachFrame(int[] px, int w, int h, String name) { final float[] d = Dna.of(px, w, h); teachFrame(px, w, h, d, know(d), name); }
    void teachFrame(int[] px, int w, int h, float[] d, float[] k, String name) {
        learn(d, k, name);
        final int side = Math.min(w, h) * 3 / 10, c = corner++ & 3, x = (c & 1) == 0 ? 0 : w - side, y = (c & 2) == 0 ? 0 : h - side;
        final float[] dc = Dna.ofRegion(px, w, h, x, y, side); learn(dc, know(dc), NOTHING);
    }

    Eyes(ModelL ml) { this.ml = ml; }

    /** Model L reads the DNA, gene by gene; each look's change scaled to length 1 */
    float[] know(float[] dna) {
        final float[] k = new float[KNOW], out = new float[LOOK], x = new float[8];
        for (int g = 0; g < GENES; g++) {
            System.arraycopy(dna, g * 8, x, 0, 8);
            ml.change(x, out);
            double s = 1e-12; for (float v : out) s += (double) v * v;
            final float inv = (float) (1 / StrictMath.sqrt(s));
            for (int i = 0; i < LOOK; i++) k[g * LOOK + i] = out[i] * inv;
        }
        return k;
    }
    static int[] q15(float[] dna, int g) { final int[] x = new int[8]; for (int i = 0; i < 8; i++) x[i] = Math.round(dna[g * 8 + i] * 32767); return x; }

    int index(String name) {
        for (int i = 0; i < names.size(); i++) if (names.get(i).equalsIgnoreCase(name)) return i;
        final int o = names.size(); names.add(name); seen.add(0);
        final AllNet[] gs = new AllNet[GENES]; for (int g = 0; g < GENES; g++) gs[g] = new AllNet(8, 1000 * (o + 1) + g);
        genes.add(gs); readers.add(new float[KNOW]); judges.add(new AllNet(8, 777 + o));
        return o;
    }

    /** what each name's gene All Nets and Model L's reader say about one photo */
    double[] mmax = new double[0], mmin = new double[0];                // Model L's knowledge per gene: the strongest and weakest look
    void scores(float[] dna, float[] know, double[] gmean, double[] gmin, double[] gmax, double[] model) {
        if (mmax.length < names.size()) { mmax = new double[names.size()]; mmin = new double[names.size()]; }
        final int n = names.size(); final int[][] x = new int[GENES][]; for (int g = 0; g < GENES; g++) x[g] = q15(dna, g);
        for (int o = 0; o < n; o++) {
            double s = 0, lo = 1, hi = 0;
            for (int g = 0; g < GENES; g++) { final double v = genes.get(o)[g].forward(x[g]) / 65536.0; s += v; lo = Math.min(lo, v); hi = Math.max(hi, v); }
            gmean[o] = s / GENES; gmin[o] = lo; gmax[o] = hi;
            final float[] w = readers.get(o); double d = 0, hiL = -9, loL = 9;
            for (int g = 0; g < GENES; g++) { double dg = 0; for (int i = g * LOOK; i < (g + 1) * LOOK; i++) dg += w[i] * know[i]; d += dg; hiL = Math.max(hiL, dg); loL = Math.min(loL, dg); }
            model[o] = d; mmax[o] = hiL; mmin[o] = loL;
        }
    }
    /** the judge's 8 inputs for name o */
    int[] judgeIn(int o, double[] gmean, double[] gmin, double[] gmax, double[] model) {
        double gOther = 0, mOther = -1;
        for (int j = 0; j < gmean.length; j++) if (j != o) { gOther = Math.max(gOther, gmean[j]); mOther = Math.max(mOther, model[j]); }
        if (gmean.length < 2) { gOther = 0.5; mOther = 0; }
        final double[] v = { 2 * model[o] - 1, 3 * (model[o] - mOther), 8 * mmax[o] - 1, 8 * mmin[o], 2 * gmean[o] - 1, 3 * (gmean[o] - gOther), 2 * gmin[o] - 1, 2 * gmax[o] - 1 };
        final int[] x = new int[8]; for (int i = 0; i < 8; i++) x[i] = (int) Math.round(Math.max(-1, Math.min(1, v[i])) * 32767);
        return x;
    }

    /** a lesson: this photo's DNA is the named thing */
    void learn(float[] dna, String name) { learn(dna, know(dna), name); }
    void learn(float[] dna, float[] know, String name) {
        final int o = index(name); seen.set(o, seen.get(o) + 1);
        final Snap now = new Snap(o, dna, know); snaps.add(now);
        for (int r = 0; r < rounds; r++) {
            final Snap s = r == 0 ? now : (r % 2 == 1 ? pickOf(o) : snaps.get(Math.floorMod(AllNet.rnd(rng), snaps.size())));
            teach(s);
        }
    }
    private Snap pickOf(int o) {
        int c = 0; for (Snap s : snaps) if (s.who == o) c++;
        int k = Math.floorMod(AllNet.rnd(rng), c); for (Snap s : snaps) if (s.who == o && k-- == 0) return s;
        return snaps.get(snaps.size() - 1);
    }
    /** one rehearsal of one kept lesson: its own name learns yes (twice), a few others learn no; every reader learns; judges learn */
    private void teach(Snap s) {
        final int n = names.size(); final int[][] x = new int[GENES][]; for (int g = 0; g < GENES; g++) x[g] = q15(s.dna, g);
        for (int g = 0; g < GENES; g++) { genes.get(s.who)[g].learn(x[g], 65536, LR); genes.get(s.who)[g].learn(x[g], 65536, LR); }
        final int others = Math.min(n - 1, 4);
        for (int k = 0; k < others; k++) { int j = Math.floorMod(AllNet.rnd(rng), n); if (j == s.who) j = (j + 1) % n; for (int g = 0; g < GENES; g++) genes.get(j)[g].learn(x[g], 0, LR); }
        if (n > 1) {                                                            // and the name whose gene All Nets were most fooled
            int hj = -1; double hv = -1;
            for (int j = 0; j < n; j++) if (j != s.who) { double v = 0; for (int g = 0; g < GENES; g++) v += genes.get(j)[g].forward(x[g]); if (v > hv) { hv = v; hj = j; } }
            for (int g = 0; g < GENES; g++) genes.get(hj)[g].learn(x[g], 0, LR);
        }
        double kk = 1e-9; for (float v : s.know) kk += (double) v * v;
        for (int j = 0; j < n; j++) {                                           // NLMS: each reader moves towards 1 for its name, 0 for others
            final float[] w = readers.get(j); double d = 0; for (int i = 0; i < KNOW; i++) d += w[i] * s.know[i];
            final double step = 0.5 * ((j == s.who ? 1 : 0) - d) / kk;
            for (int i = 0; i < KNOW; i++) w[i] += (float) (step * s.know[i]);
        }
        if (n < 2) return;                                                      // one name: nothing to choose between yet
        final double[] gm = new double[n], gl = new double[n], gh = new double[n], md = new double[n];
        scores(s.dna, s.know, gm, gl, gh, md);
        judges.get(s.who).learn(judgeIn(s.who, gm, gl, gh, md), 65536, LR);     // this name's judge: yes
        final boolean[] used = new boolean[n]; used[s.who] = true;
        for (int h = 0; h < Math.min(2, n - 1); h++) {                          // the judges of the two most tempting wrong names: no
            int hard = -1; double best = -9; for (int j = 0; j < n; j++) if (!used[j]) { final double v = gm[j] + md[j]; if (v > best) { best = v; hard = j; } }
            used[hard] = true; judges.get(hard).learn(judgeIn(hard, gm, gl, gh, md), 0, LR);
        }
    }

    /** kept on the phone between runs: names, every brain, and each lesson's DNA and Model L knowledge, all exact */
    void save(java.io.File f) throws java.io.IOException {
        final java.io.File tmp = new java.io.File(f.getPath() + ".tmp");
        try (java.io.DataOutputStream o = new java.io.DataOutputStream(new java.io.BufferedOutputStream(new java.io.FileOutputStream(tmp), 1 << 16))) {
            o.writeInt(4); o.writeInt(names.size()); o.writeInt(rng[0]);
            for (int i = 0; i < names.size(); i++) {
                o.writeUTF(names.get(i)); o.writeInt(seen.get(i));
                for (int g = 0; g <= GENES; g++) writeNet(o, g < GENES ? genes.get(i)[g] : judges.get(i));
                for (float v : readers.get(i)) o.writeFloat(v);
            }
            o.writeInt(snaps.size());
            for (Snap s : snaps) {
                o.writeInt(s.who); for (float v : s.dna) o.writeFloat(v); for (float v : s.know) o.writeFloat(v);   // exact, so learning goes on bit for bit
            }
        }
        if (!tmp.renameTo(f)) throw new java.io.IOException("could not save");
    }
    /** an All Net with 8 inputs, whole: its learned numbers and its learning state (AllNet.write is sized for the chip's 4-input nets) */
    static void writeNet(java.io.DataOutputStream o, AllNet n) throws java.io.IOException {
        o.writeInt(n.d); o.writeInt(n.num); o.writeInt(n.t);
        for (int v : n.p) o.writeInt(v); for (int v : n.m) o.writeInt(v); for (int v : n.a) o.writeInt(v); o.write(n.e);
    }
    static AllNet readNet(java.io.DataInputStream in) throws java.io.IOException {
        final AllNet n = new AllNet(8, 0); n.d = in.readInt(); n.num = in.readInt(); n.t = in.readInt();
        for (int i = 0; i < n.p.length; i++) n.p[i] = in.readInt(); for (int i = 0; i < n.m.length; i++) n.m[i] = in.readInt(); for (int i = 0; i < n.a.length; i++) n.a[i] = in.readInt();
        in.readFully(n.e); return n;
    }
    static Eyes load(java.io.File f, ModelL ml) throws java.io.IOException {
        final Eyes e = new Eyes(ml);
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.BufferedInputStream(new java.io.FileInputStream(f), 1 << 16))) {
            if (in.readInt() != 4) throw new java.io.IOException("unknown version");
            final int n = in.readInt(); e.rng[0] = in.readInt();
            for (int i = 0; i < n; i++) {
                e.names.add(in.readUTF()); e.seen.add(in.readInt());
                final AllNet[] gs = new AllNet[GENES]; AllNet jd = null;
                for (int g = 0; g <= GENES; g++) { final AllNet a = readNet(in); if (g < GENES) gs[g] = a; else jd = a; }
                final float[] w = new float[KNOW]; for (int k = 0; k < KNOW; k++) w[k] = in.readFloat();
                e.genes.add(gs); e.readers.add(w); e.judges.add(jd);
            }
            final int m = in.readInt();
            for (int j = 0; j < m; j++) {
                final int who = in.readInt(); final float[] d = new float[Dna.LEN]; for (int k = 0; k < d.length; k++) d[k] = in.readFloat();
                final float[] kn = new float[KNOW]; for (int k = 0; k < KNOW; k++) kn[k] = in.readFloat();
                e.snaps.add(new Snap(who, d, kn));
            }
        }
        return e;
    }

    static final class Found { int x, y, side; double conf; boolean top; int looked; }
    /** where is `target` in this picture? Squares of 4 sizes; the target's 8 gene All Nets screen them all (fast), then Model L looks at
     *  the best 3 and every name's judge decides. Returns the square where the target is surest (top = it is the first answer there). */
    Found find(int[] px, int w, int h, int target) {
        final int s0 = Math.min(w, h); final List<int[]> wins = new ArrayList<>();
        for (double f : new double[]{1.0, 0.72, 0.5, 0.36}) {
            final int side = Math.max(8, (int) (s0 * f)), step = Math.max(2, side / 2);
            for (int y = 0; ; y = Math.min(y + step, h - side)) { for (int x = 0; ; x = Math.min(x + step, w - side)) { wins.add(new int[]{x, y, side}); if (x >= w - side) break; } if (y >= h - side) break; }
        }
        final int m = wins.size(); final float[][] dn = new float[m][]; final double[] g = new double[m];
        for (int i = 0; i < m; i++) {
            final int[] wv = wins.get(i); dn[i] = Dna.ofRegion(px, w, h, wv[0], wv[1], wv[2]); double s = 0;
            for (int gg = 0; gg < GENES; gg++) s += genes.get(target)[gg].forward(q15(dn[i], gg));
            g[i] = s / GENES / 65536.0;
        }
        final Integer[] idx = new Integer[m]; for (int i = 0; i < m; i++) idx[i] = i;
        java.util.Arrays.sort(idx, (p, q) -> Double.compare(g[q], g[p]));
        Found best = null; double bestRank = -9;
        for (int k = 0; k < Math.min(3, m); k++) {
            final int i = idx[k]; final Answer a = identify(dn[i], know(dn[i]));
            final double c = a.score[target]; final boolean top = a.who == target && !a.nothing; final double rank = (top ? 1 : 0) + c;
            if (rank > bestRank) { bestRank = rank; best = new Found(); best.x = wins.get(i)[0]; best.y = wins.get(i)[1]; best.side = wins.get(i)[2]; best.conf = c; best.top = top; }
        }
        if (best != null) best.looked = m;
        return best;
    }

    /** what is this? */
    Answer identify(float[] dna) { return identify(dna, know(dna)); }
    Answer identify(float[] dna, float[] know) {
        final Answer a = new Answer(); final int n = names.size(); if (n == 0) return a;
        final double[] gm = new double[n], gl = new double[n], gh = new double[n], md = new double[n], sc = new double[n];
        scores(dna, know, gm, gl, gh, md);
        for (int o = 0; o < n; o++) sc[o] = n < 2 ? 0 : judges.get(o).forward(judgeIn(o, gm, gl, gh, md)) / 65536.0;   // one name alone: nothing to tell it from yet
        final Integer[] idx = new Integer[n]; for (int i = 0; i < n; i++) idx[i] = i;
        java.util.Arrays.sort(idx, (p, q) -> Double.compare(sc[q], sc[p]));
        int k = 0; final int[] top = new int[n]; for (int i = 0; i < n; i++) if (!hidden(idx[i])) top[k++] = idx[i];
        a.top = java.util.Arrays.copyOf(top, Math.min(3, k)); a.score = sc; a.genes = gm; a.model = md;
        if (k == 0) return a;
        a.who = a.top[0]; a.name = names.get(a.who); a.conf = sc[a.who]; a.sim = sim(know, a.who);
        a.nothing = hidden(idx[0]) || a.sim < tau || (n < 2 && a.sim < tau);  // "nothing" won, or it doesn't look like this name's lessons
        if (n < 2 && !a.nothing) a.conf = a.sim;
        return a;
    }
}
