package ai.modell.eyes;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Model L's cell, as the review studies read it (few.changes, "modell"): 8 numbers are pushed one per slice into a copy of its memory at
 * the first place while the copy echoes the 8 recorded slices that follow it; what the copy then holds, minus what it would hold with no
 * push, is the change (1,920 numbers) that readers read. The weights are the packed file's bytes times their scales, as on the Mac.
 *
 * Exactness: plain float sums in a fixed order (Java never fuses multiply and add) and StrictMath for exp and tanh, so every phone and the
 * Mac's JVM give the same bits. Rows are shared between threads by blocks of 64, each row summed by one thread in the same order.
 */
final class ModelL {
    final int H, D, NB, T, NR;
    final int[] bi, bj;
    final float[][] W = new float[3][];
    final float[] G, dirs, mem, twin;
    final float size;
    final int[][] byRow;                                                // the wired blocks of each row of 64, in file order
    private final ExecutorService pool;
    private final int threads;
    private final float[] h, hp, a0, a1, a2, rh, z;

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream(1 << 22);
        byte[] b = new byte[1 << 16];
        for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        in.close();
        return o.toByteArray();
    }

    ModelL(InputStream in, int threads) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(readAll(in)).order(ByteOrder.LITTLE_ENDIAN);
        if (b.get() != 'M' || b.get() != 'L' || b.get() != 'E' || b.get() != '1') throw new IOException("not Model L");
        H = b.getInt(); D = b.getInt(); NB = b.getInt(); T = b.getInt(); NR = H / D;
        bi = new int[NB]; bj = new int[NB];
        for (int k = 0; k < NB; k++) { bi[k] = b.getInt(); bj[k] = b.getInt(); }
        double[] sc = {b.getDouble(), b.getDouble(), b.getDouble()};
        for (int g = 0; g < 3; g++) {
            float[] w = new float[NB * D * D];
            for (int k = 0; k < w.length; k++) w[k] = (float) ((double) b.get() * sc[g]);   // as numpy: int8 -> float64, times scale, -> float32
            W[g] = w;
        }
        G = new float[T * 3 * H]; for (int k = 0; k < G.length; k++) G[k] = b.getFloat();
        dirs = new float[T * H]; for (int k = 0; k < dirs.length; k++) dirs[k] = b.getFloat();
        mem = new float[H]; for (int k = 0; k < H; k++) mem[k] = b.getFloat();
        size = (float) b.getDouble();
        int[] cnt = new int[NR];
        for (int k = 0; k < NB; k++) cnt[bi[k]]++;
        byRow = new int[NR][];
        for (int r = 0; r < NR; r++) byRow[r] = new int[cnt[r]];
        int[] f = new int[NR];
        for (int k = 0; k < NB; k++) byRow[bi[k]][f[bi[k]]++] = k;
        this.threads = Math.max(1, threads);
        pool = this.threads > 1 ? Executors.newFixedThreadPool(this.threads, r -> { Thread t = new Thread(r, "modell"); t.setDaemon(true); return t; }) : null;
        h = new float[H]; hp = new float[H]; a0 = new float[H]; a1 = new float[H]; a2 = new float[H]; rh = new float[H]; z = new float[H];
        twin = new float[H];
        System.arraycopy(mem, 0, twin, 0, H);
        for (int t = 0; t < T; t++) step(twin, t);
    }

    /** multiply-adds in one change (the 8 slices) */
    long cost() { return (long) T * 3 * NB * D * D; }

    /** out[rows of row-block r] = W[g] * v over that row's wired blocks */
    private void wires(float[] Wg, float[] v, float[] out, int r) {
        final int ro = r * D;
        for (int i = 0; i < D; i++) out[ro + i] = 0f;
        for (int k : byRow[r]) {
            final int co = bj[k] * D, wo = k * D * D;
            for (int i = 0; i < D; i += 4) {                            // 4 rows side by side; each row still summed in the same order
                float s0 = 0f, s1 = 0f, s2 = 0f, s3 = 0f;
                final int r0 = wo + i * D, r1 = r0 + D, r2 = r1 + D, r3 = r2 + D;
                for (int c = 0; c < D; c++) {
                    final float x = v[co + c];
                    s0 += Wg[r0 + c] * x; s1 += Wg[r1 + c] * x; s2 += Wg[r2 + c] * x; s3 += Wg[r3 + c] * x;
                }
                out[ro + i] += s0; out[ro + i + 1] += s1; out[ro + i + 2] += s2; out[ro + i + 3] += s3;
            }
        }
    }

    private static float sig(float x) { return (float) (1.0 / (1.0 + StrictMath.exp(-(double) x))); }

    private interface RowJob { void run(int r); }

    private void rows(RowJob job) {
        if (pool == null) { for (int r = 0; r < NR; r++) job.run(r); return; }
        List<Callable<Void>> list = new ArrayList<>(threads);
        for (int t = 0; t < threads; t++) {
            final int t0 = t;
            list.add(() -> { for (int r = t0; r < NR; r += threads) job.run(r); return null; });
        }
        try { for (java.util.concurrent.Future<Void> fu : pool.invokeAll(list)) fu.get(); }
        catch (Exception e) { throw new RuntimeException(e); }
    }

    /** one slice: x <- the cell's next state after hearing recorded slice t (a GRU step with the wired blocks only) */
    private void step(float[] x, int t) {
        final int g0 = t * 3 * H;
        rows(r -> {
            wires(W[0], x, a0, r); wires(W[1], x, a1, r);
            for (int i = r * D, e = i + D; i < e; i++) {
                final float rr = sig(G[g0 + i] + a0[i]);
                z[i] = sig(G[g0 + H + i] + a1[i]);
                rh[i] = rr * x[i];
            }
        });
        rows(r -> {
            wires(W[2], rh, a2, r);
            for (int i = r * D, e = i + D; i < e; i++) {
                final float n = (float) StrictMath.tanh((double) (G[g0 + 2 * H + i] + a2[i]));
                hp[i] = (1f - z[i]) * n + z[i] * x[i];
            }
        });
        System.arraycopy(hp, 0, x, 0, H);
    }

    /** number t pushed into the copy along its own direction (clipped at 6, as few.changes does) */
    private void push(float[] s, float x, int t) {
        float w = x / 2.0f;
        if (w > 3f) w = 3f; else if (w < -3f) w = -3f;
        final float sw = size * w;
        final int d0 = t * H;
        for (int i = 0; i < H; i++) s[i] = s[i] + sw * dirs[d0 + i];
    }

    /** the change for 8 numbers between -1 and 1 */
    synchronized void change(float[] x8, float[] out) {
        System.arraycopy(mem, 0, h, 0, H);
        for (int t = 0; t < T; t++) { push(h, x8[t], t); step(h, t); }
        for (int i = 0; i < H; i++) out[i] = h[i] - twin[i];
    }

    /** the copy after hearing the first 4 numbers (the situation); every element on one screen starts from it */
    synchronized float[] begin(float[] x4) {
        final float[] s = new float[H];
        System.arraycopy(mem, 0, s, 0, H);
        for (int t = 0; t < 4; t++) { push(s, x4[t], t); step(s, t); }
        return s;
    }

    /** then the last 4 numbers (one element): the same bits as change() on all 8, at half the cost */
    synchronized void finish(float[] state, float[] x4, float[] out) {
        System.arraycopy(state, 0, h, 0, H);
        for (int t = 4; t < T; t++) { push(h, x4[t - 4], t); step(h, t); }
        for (int i = 0; i < H; i++) out[i] = h[i] - twin[i];
    }

    void close() { if (pool != null) pool.shutdownNow(); }
}
