package ai.modell.eyes;

import static ai.modell.eyes.AnTables.*;

/**
 * The chip's All Net (../work-allnet-pico/an.c) in Java, bit for bit: whole numbers only, 30 units, 168 wires, 3 rounds, one answer
 * between 0 and 1; it learns online, one example at a time. Java's int is the chip's int32 (two's complement, wrapping), >>> is its
 * unsigned shift, so every phone gets the same bits as the Mac and the $4 Pico.
 *
 * Learned numbers p Q20, signals Q15, sums Q19, slopes of the raw answer Q16, slopes with the error and their running mean and size
 * Q28. The state is the same as the chip's an_net (349 numbers each of p, m, a, e, for up to 4 inputs).
 */
final class AllNet {
    static final int K = 3, IN = 8, MAX = N * IN + N + L + N + 1;     // 469 (the chip build with AN_IN 8)
    static final int FLOOR = 4096, ONE = 32768;

    int d, num;
    int t;                                                             // examples learned (unsigned on the chip)
    final int[] p = new int[MAX], m = new int[MAX], a = new int[MAX];
    final byte[] e = new byte[MAX];

    static int num(int d) { return N * d + N + L + N + 1; }

    // ---- chance numbers (mulberry32), as on the chip ----
    static int rnd(int[] s) {
        s[0] += 0x6D2B79F5;
        int t = s[0];
        t = (t ^ (t >>> 15)) * (t | 1);
        t ^= t + (t ^ (t >>> 7)) * (t | 61);
        return t ^ (t >>> 14);
    }
    static int bell(int[] s) {
        int v = -6 * 65536;
        for (int i = 0; i < 12; i++) v += rnd(s) >>> 16;
        return v;
    }
    static int isqrt(int x) {                                          // x below 2^31 here
        int r = 0, b = 1 << 30;
        while (b > x) b >>= 2;
        while (b != 0) { if (x >= r + b) { x -= r + b; r = (r >> 1) + b; } else r >>= 1; b >>= 2; }
        return r;
    }

    static int mul16(int a, int b) { return (a >> 16) * b + (((a & 0xffff) * b) >> 16); }
    static int mul15(int a, int b) { return (a >> 15) * b + (((a & 0x7fff) * b) >> 15); }

    static int squash(int z) {                                         // tanh: Q19 in, Q15 out
        final int s = z >> 31;
        final int u = (z ^ s) - s;
        if (Integer.compareUnsigned(u, 8 << 19) >= 0) return (32767 ^ s) - s;
        final int i = u >>> 13;
        final int lo = TANH[i], v = lo + (((TANH[i + 1] - lo) * (u & 8191)) >> 13);
        return (v ^ s) - s;
    }

    AllNet(int d, int seed, int gu, int gw, int gb) {
        int[] s = {seed};
        this.d = d; num = num(d); t = 0;
        int k = 0;
        for (int i = 0; i < N * d; i++) p[k++] = (bell(s) * gu) >> 4;            // Q16 * Q8 -> Q20
        for (int i = 0; i < N; i++) p[k++] = (bell(s) * gb) >> 4;
        int[] draw = new int[L];
        for (int l = 0; l < L; l++) draw[l] = bell(s);                           // in the package's order of wires
        for (int l = 0; l < L; l++) {
            final int i = TO[l];
            final int r = isqrt((AT[i + 1] - AT[i]) << 16);
            p[k++] = (int) (((long) draw[OLD[l]] * gw * 16) / r);                 // size gw / sqrt(wires in)
        }
        for (int i = 0; i < N; i++) p[k++] = (int) (((long) bell(s) * 2991) >> 10);  // 16 / sqrt(30)
        p[k] = 0;
    }
    AllNet(int d, int seed) { this(d, seed, 1536, 768, 896); }           // the chip's starting sizes

    // ---- one answer ----
    final short[][] h = new short[K][N];                                // scratch (one net is used by one thread at a time)
    final int[] in = new int[N];

    /** inputs Q15 -> the answer, 1 to 65535 (Q16) */
    int forward(int[] x) {
        final int bOff = N * d, w0 = bOff + N, vOff = w0 + L;
        int U = 0;
        for (int i = 0; i < N; i++) {
            int z = p[bOff + i] >> 1;
            for (int q = 0; q < d; q++) z += mul16(p[U++], x[q]);
            in[i] = z; h[0][i] = (short) squash(z);
        }
        for (int r = 1; r < K; r++) {
            final short[] hp = h[r - 1], hr = h[r];
            int w = w0, f = 0;
            for (int i = 0; i < N; i++) {
                int z = in[i];
                for (int c = COUNT[i]; c > 0; c--) { z += mul16(p[w++], hp[FROM[f++]]); }
                hr[i] = (short) squash(z);
            }
        }
        int o = p[vOff + N] >> 1;
        for (int i = 0; i < N; i++) o += mul16(p[vOff + i], h[K - 1][i]);
        return 32768 + squash(o >> 1);
    }

    // ---- one learning step, in the chip's phases and halves ----
    private final int[] J = new int[MAX];
    private final int[][] dp = new int[2][N], next = new int[2][N];
    private int guess, er;
    private static final int HALF_UNIT = 16;

    /** label Q16, learning rate Q20; returns the guess made before being told */
    int learn(int[] x, int label, int lr) {
        for (int ph = 0; ph < 10; ph++) { phase(x, label, lr, 0, ph); phase(x, label, lr, 1, ph); }
        return guess;
    }

    private void phase(int[] x, int label, int lr, int half, int ph) {
        final int u0 = half != 0 ? HALF_UNIT : 0, u1 = half != 0 ? N : HALF_UNIT;
        final int bOff = N * d, w0 = bOff + N, vOff = w0 + L;
        switch (ph) {
            case 0: {                                                    // what every unit hears from outside, and round 1
                int U = u0 * d;
                for (int i = u0; i < u1; i++) {
                    int z = p[bOff + i] >> 1;
                    for (int q = 0; q < d; q++) z += mul16(p[U++], x[q]);
                    in[i] = z; h[0][i] = (short) squash(z);
                }
                return;
            }
            case 1: case 2: {                                            // rounds 2 and 3
                final short[] hp = h[ph - 1], hr = h[ph];
                int w = w0 + AT[u0], f = AT[u0];
                for (int i = u0; i < u1; i++) {
                    int z = in[i];
                    for (int c = COUNT[i]; c > 0; c--) z += mul16(p[w++], hp[FROM[f++]]);
                    hr[i] = (short) squash(z);
                }
                return;
            }
            case 3: {                                                    // the answer, the error; the slopes start at 0
                final int Jb = N * d;
                if (half != 0) {
                    for (int j = Jb + N; j < Jb + N + L; j++) J[j] = 0;
                    for (int i = 0; i < N; i++) J[Jb + i] = 0;
                    return;
                }
                int o = p[vOff + N] >> 1;
                final short[] hk = h[K - 1];
                final int Jv = Jb + N + L;
                for (int i = 0; i < N; i++) {
                    final int vi = p[vOff + i], s = hk[i];
                    o += mul16(vi, s); J[Jv + i] = s * 2; dp[0][i] = vi >> 4; dp[1][i] = 0;
                }
                J[Jv + N] = 65536;
                guess = 32768 + squash(o >> 1);
                int e2 = (guess - label) >> 1;
                if (e2 > 32767) e2 = 32767; else if (e2 < -32767) e2 = -32767;
                er = e2; t++;
                return;
            }
            case 4: case 6: {                                            // back through rounds 3 and 2
                final int tt = ph == 4 ? 2 : 1;
                final short[] hh = h[tt], hp = h[tt - 1];
                int w = w0 + AT[u0], f = AT[u0];
                final int Jb = N * d;
                int Jw = Jb + N + AT[u0];
                final int[] nx = next[half];
                for (int i = 0; i < N; i++) nx[i] = 0;
                for (int i = u0; i < u1; i++) {
                    final int hi = hh[i], bend = ((1 << 30) - hi * hi) >> 15, di = dp[0][i] + dp[1][i];
                    final int g = mul15(di, bend);
                    J[Jb + i] += g;
                    int s = g >> 4; if (s > 32767) s = 32767; else if (s < -32767) s = -32767;   // Q12
                    for (int c = COUNT[i]; c > 0; c--) {
                        final int j = FROM[f++];
                        final int wl = p[w++];
                        J[Jw++] += (s * hp[j]) >> 11;
                        nx[j] += mul16(wl, s);
                    }
                }
                return;
            }
            case 5: case 7:                                              // what arrived at every unit becomes the next round's slopes
                for (int i = u0; i < u1; i++) { dp[0][i] = next[0][i] + next[1][i]; dp[1][i] = 0; }
                return;
            case 8: {                                                    // back through round 1, and to what comes from outside
                final short[] h0 = h[0];
                final int Jb = N * d;
                int JU = u0 * d;
                for (int i = u0; i < u1; i++) {
                    final int hi = h0[i], bend = ((1 << 30) - hi * hi) >> 15, di = dp[0][i];
                    final int g = J[Jb + i] + mul15(di, bend);
                    J[Jb + i] = g;
                    for (int q = 0; q < d; q++) { final int xq = x[q]; J[JU++] = (g >> 15) * xq + (((g & 0x7fff) * xq) >> 15); }
                }
                return;
            }
            default: {
                final int mid = num / 2;
                adjust(lr, half != 0 ? mid : 0, half != 0 ? num : mid);
            }
        }
    }

    /** each number moves by the learning rate times (mean slope / size of its slopes) */
    private void adjust(int lr, int from, int to) {
        final int now = t;
        int sa = 10;
        if (Integer.compareUnsigned(now, 1024) < 0) { sa = 0; while (Integer.compareUnsigned(2 << sa, now) <= 0) sa++; }
        final int most = (1 << 27) - 1;
        if (Integer.compareUnsigned(now, 8) >= 0) {
            for (int k = from; k < to; k++) {
                final int j = J[k];
                int g = (((j >> 16) * er) << 9) + (((j & 0xffff) * er) >> 7);
                if (g > most) g = most; else if (g < -most) g = -most;
                g <<= 4;
                J[k] = g;
                int f = (g >> 1) - (m[k] >> 1);
                final int sg = f >> 31;
                f = (f ^ sg) - sg;
                int inc = f >> 3; inc += f >> 4; inc += f >> 6; inc++;
                m[k] += (inc ^ sg) - sg;
            }
        } else {
            final int sm = Integer.compareUnsigned(now, 2) < 0 ? 0 : Integer.compareUnsigned(now, 4) < 0 ? 1 : 2;
            for (int k = from; k < to; k++) {
                final int j = J[k];
                int g = ((j >> 16) * er) * 512 + (((j & 0xffff) * er) >> 7);
                if (g > most) g = most; else if (g < -most) g = -most;
                g *= 16;
                J[k] = g;
                m[k] += (int) (((long) g - m[k]) >> sm);
            }
        }
        for (int k = from; k < to; k++) {                                // the running size
            int g = J[k];
            final int sg = g >> 31;
            g = (g ^ sg) - sg;
            a[k] += (g - a[k]) >> sa;
        }
        final int step = Integer.compareUnsigned(now, 64) < 0 ? 1 : 8;  // how far each size is shifted down
        int c = step == 1 ? from : from + ((now - from) & 7);
        for (; c < to; c += step) {
            int y = (a[c] + FLOOR) >>> 13, ee = 0;
            while (y != 0) { ee++; y >>>= 1; }
            e[c] = (byte) ee;
        }
        for (int k = from; k < to; k++) {
            final int ee = e[k];
            int low = (a[k] + FLOOR) >>> ee;
            if (low == 0) low = 1;                                       // never reached on the chip (it would divide by zero)
            int mm = m[k] >> ee;
            if (mm > 65535) mm = 65535; else if (mm < -65535) mm = -65535;
            int r = (mm * 8192) / low;                                   // mean over size, Q13 (truncating, as C)
            if (r > 65535) r = 65535; else if (r < -65535) r = -65535;
            p[k] -= (r * lr + 4096) >> 13;
        }
    }

    /** a digest of the learned numbers (the chip's an_sum) */
    int sum() {
        int hsh = 0x811C9DC5;
        for (int k = 0; k < num; k++) for (int i = 0; i < 4; i++) { hsh ^= (p[k] >>> (8 * i)) & 255; hsh *= 16777619; }
        return hsh;
    }

    // ---- the chip's byte layout of an_net (little-endian), so nets move between phone, Mac and chip ----
    static final int BYTES = 4552;
    void write(java.nio.ByteBuffer b) {
        b.putInt(d); b.putInt(num); b.putInt(t);
        for (int v : p) b.putInt(v);
        for (int v : m) b.putInt(v);
        for (int v : a) b.putInt(v);
        b.put(e);
        b.put(new byte[BYTES - (12 + 12 * MAX + MAX)]);
    }
    static AllNet read(java.nio.ByteBuffer b) {
        AllNet n = new AllNet();
        n.d = b.getInt(); n.num = b.getInt(); n.t = b.getInt();
        for (int i = 0; i < MAX; i++) n.p[i] = b.getInt();
        for (int i = 0; i < MAX; i++) n.m[i] = b.getInt();
        for (int i = 0; i < MAX; i++) n.a[i] = b.getInt();
        b.get(n.e);
        b.position(b.position() + BYTES - (12 + 12 * MAX + MAX));
        return n;
    }
    private AllNet() {}
}
