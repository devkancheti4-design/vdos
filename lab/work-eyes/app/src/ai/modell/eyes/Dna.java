package ai.modell.eyes;

/**
 * The DNA of what the camera sees: a fixed handler (it never learns) that turns a photo into 8 genes of 8 numbers, each between -1 and 1.
 * The object is taken to be what differs from the photo's border; if that fails (too little or too much), the middle of the photo is used.
 *   gene 0  colour        mean red, green, blue; two chroma numbers; saturation; brightness; how colourful
 *   gene 1  hues          how much of each of 8 hues (weighted by saturation)
 *   gene 2  edges         how much edge runs in each of 8 directions
 *   gene 3  rings         brightness and saturation in 4 rings from the object's centre
 *   gene 4  shape         size, centre, spread, elongation, the direction of its long axis
 *   gene 5  texture       edge strength, edge density, contrast, colour spread, fill, coarse edges, fine over coarse, dark share
 *   gene 6  quadrants     brightness and saturation in the 4 quarters around the object's centre
 *   gene 7  layout        edge density in the 4 quarters; red-green and blue-yellow, overall and top-bottom / left-right
 * Plain float arithmetic in a fixed order and StrictMath, so the phone and the Mac give the same DNA for the same pixels.
 */
final class Dna {
    static final int S = 32, GENES = 8, LEN = 64;

    /** argb pixels (w x h, row by row) -> 64 numbers. The central square is used. */
    static float[] of(int[] argb, int w, int h) { final int side = Math.min(w, h); return ofRegion(argb, w, h, (w - side) / 2, (h - side) / 2, side); }
    /** the DNA of one square of the photo (ox, oy, side): used to find a thing anywhere in the picture */
    static float[] ofRegion(int[] argb, int w, int h, int ox, int oy, int side) {
        final float[] R = new float[S * S], G = new float[S * S], B = new float[S * S];
        for (int i = 0; i < S; i++) for (int j = 0; j < S; j++) {                 // area average into 32 x 32
            final int y0 = oy + i * side / S, y1 = Math.max(y0 + 1, oy + (i + 1) * side / S), x0 = ox + j * side / S, x1 = Math.max(x0 + 1, ox + (j + 1) * side / S);
            long r = 0, g = 0, b = 0; int n = 0;
            for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) { final int c = argb[y * w + x]; r += (c >> 16) & 255; g += (c >> 8) & 255; b += c & 255; n++; }
            R[i * S + j] = r / (255f * n); G[i * S + j] = g / (255f * n); B[i * S + j] = b / (255f * n);
        }
        return genes(R, G, B);
    }

    static float clip(double v) { return (float) Math.max(-1, Math.min(1, v)); }
    static float unit(double v) { return clip(2 * v - 1); }                       // 0..1 -> -1..1
    static float share(double f) { return clip(2 * StrictMath.sqrt(Math.max(0, f)) - 1); }

    static float[] genes(float[] R, float[] G, float[] B) {
        final int n = S * S;
        final float[] V = new float[n], Sat = new float[n], Hue = new float[n], Y = new float[n], rc = new float[n], gc = new float[n];
        for (int p = 0; p < n; p++) {
            final float r = R[p], g = G[p], b = B[p], mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b)), sum = r + g + b + 1e-6f;
            V[p] = mx; Sat[p] = mx > 1e-6f ? (mx - mn) / mx : 0; Y[p] = 0.299f * r + 0.587f * g + 0.114f * b; rc[p] = r / sum; gc[p] = g / sum;
            float hh = 0; final float d = mx - mn;
            if (d > 1e-6f) { if (mx == r) hh = ((g - b) / d) / 6f; else if (mx == g) hh = (2 + (b - r) / d) / 6f; else hh = (4 + (r - g) / d) / 6f; if (hh < 0) hh += 1; }
            Hue[p] = hh;
        }
        // the object: what differs from the border's median colour
        final int nb = 4 * (S - 1); final float[] br = new float[nb], bg = new float[nb], bb = new float[nb]; int k = 0;
        for (int i = 0; i < S; i++) for (int j = 0; j < S; j++) if (i == 0 || j == 0 || i == S - 1 || j == S - 1) { br[k] = R[i * S + j]; bg[k] = G[i * S + j]; bb[k] = B[i * S + j]; k++; }
        final float mr = median(br, k), mg = median(bg, k), mb = median(bb, k);
        final float[] w = new float[n]; int on = 0;
        for (int p = 0; p < n; p++) { final double dr = R[p] - mr, dg = G[p] - mg, db = B[p] - mb; if (StrictMath.sqrt(dr * dr + dg * dg + db * db) > 0.12) { w[p] = 1; on++; } }
        if (on < n * 0.03 || on > n * 0.95) {                                     // no clear object: weight the middle
            on = 0;
            for (int i = 0; i < S; i++) for (int j = 0; j < S; j++) { final double dy = (i + 0.5) / S - 0.5, dx = (j + 0.5) / S - 0.5; w[i * S + j] = (float) StrictMath.exp(-(dx * dx + dy * dy) / (2 * 0.2 * 0.2)); }
        }
        double W = 0, cx = 0, cy = 0;
        for (int i = 0; i < S; i++) for (int j = 0; j < S; j++) { final double q = w[i * S + j]; W += q; cx += q * (j + 0.5) / S; cy += q * (i + 0.5) / S; }
        W = Math.max(W, 1e-6); cx /= W; cy /= W;
        // edges (Sobel on brightness), weighted by the object grown by one pixel
        final float[] mag = new float[n], ang = new float[n], wd = new float[n];
        for (int i = 1; i < S - 1; i++) for (int j = 1; j < S - 1; j++) {
            final int p = i * S + j;
            final float gx = (Y[p - S + 1] + 2 * Y[p + 1] + Y[p + S + 1]) - (Y[p - S - 1] + 2 * Y[p - 1] + Y[p + S - 1]);
            final float gy = (Y[p + S - 1] + 2 * Y[p + S] + Y[p + S + 1]) - (Y[p - S - 1] + 2 * Y[p - S] + Y[p - S + 1]);
            mag[p] = (float) StrictMath.sqrt(gx * gx + gy * gy) / 4f;
            double a = StrictMath.atan2(gy, gx); if (a < 0) a += Math.PI; if (a >= Math.PI) a -= Math.PI; ang[p] = (float) a;
            float m = 0; for (int di = -1; di <= 1; di++) for (int dj = -1; dj <= 1; dj++) m = Math.max(m, w[p + di * S + dj]); wd[p] = m;
        }
        final float[] out = new float[LEN];
        // gene 0: colour
        double mR = 0, mG = 0, mB = 0, mrc = 0, mgc = 0, mS = 0, mV = 0;
        for (int p = 0; p < n; p++) { final double q = w[p]; mR += q * R[p]; mG += q * G[p]; mB += q * B[p]; mrc += q * rc[p]; mgc += q * gc[p]; mS += q * Sat[p]; mV += q * V[p]; }
        mR /= W; mG /= W; mB /= W; mrc /= W; mgc /= W; mS /= W; mV /= W;
        double vc = 0; for (int p = 0; p < n; p++) { final double a = rc[p] - mrc, b = gc[p] - mgc; vc += w[p] * (a * a + b * b); }
        vc = StrictMath.sqrt(vc / W);
        put(out, 0, unit(mR), unit(mG), unit(mB), clip((mrc - 1 / 3.0) * 4), clip((mgc - 1 / 3.0) * 4), unit(mS), unit(mV), unit(StrictMath.tanh(vc * 8)));
        // gene 1: hues, 8 soft bins weighted by saturation and brightness
        final double[] hb = new double[8]; double hs = 1e-6;
        for (int p = 0; p < n; p++) { final double q = w[p] * Sat[p] * V[p]; if (q <= 0) continue; final double x = Hue[p] * 8; final int b0 = ((int) x) % 8, b1 = (b0 + 1) % 8; final double f = x - Math.floor(x); hb[b0] += q * (1 - f); hb[b1] += q * f; hs += q; }
        for (int b = 0; b < 8; b++) out[8 + b] = share(hb[b] / hs);
        // gene 2: edge directions, 8 soft bins over half a turn
        final double[] eb = new double[8]; double es = 1e-6;
        for (int p = 0; p < n; p++) { final double q = wd[p] * mag[p]; if (q <= 0) continue; final double x = ang[p] / Math.PI * 8; final int b0 = ((int) x) % 8, b1 = (b0 + 1) % 8; final double f = x - Math.floor(x); eb[b0] += q * (1 - f); eb[b1] += q * f; es += q; }
        for (int b = 0; b < 8; b++) out[16 + b] = share(eb[b] / es);
        // gene 3: rings from the centre
        double rmax = 1e-6; for (int i = 0; i < S; i++) for (int j = 0; j < S; j++) if (w[i * S + j] > 0.5) rmax = Math.max(rmax, StrictMath.hypot((j + 0.5) / S - cx, (i + 0.5) / S - cy));
        if (rmax < 0.05) rmax = 0.5;
        final double[] rv = new double[4], rs = new double[4], rw = new double[4];
        for (int i = 0; i < S; i++) for (int j = 0; j < S; j++) { final int p = i * S + j; final double q = w[p]; if (q <= 0) continue; final int ring = Math.min(3, (int) (StrictMath.hypot((j + 0.5) / S - cx, (i + 0.5) / S - cy) / rmax * 4)); rv[ring] += q * V[p]; rs[ring] += q * Sat[p]; rw[ring] += q; }
        for (int r = 0; r < 4; r++) { out[24 + r] = rw[r] > 0 ? clip((rv[r] / rw[r] - mV) * 3) : 0; out[28 + r] = rw[r] > 0 ? clip((rs[r] / rw[r] - mS) * 3) : 0; }
        // gene 4: shape
        double sxx = 0, syy = 0, sxy = 0;
        for (int i = 0; i < S; i++) for (int j = 0; j < S; j++) { final double q = w[i * S + j], dx = (j + 0.5) / S - cx, dy = (i + 0.5) / S - cy; sxx += q * dx * dx; syy += q * dy * dy; sxy += q * dx * dy; }
        sxx /= W; syy /= W; sxy /= W;
        final double tr = sxx + syy, det = sxx * syy - sxy * sxy, disc = StrictMath.sqrt(Math.max(0, tr * tr / 4 - det)), l1 = tr / 2 + disc, l2 = Math.max(0, tr / 2 - disc);
        final double elong = l1 > 1e-9 ? 1 - l2 / l1 : 0, theta = 0.5 * StrictMath.atan2(2 * sxy, sxx - syy);
        put(out, 32, share(W / n), unit(cx), unit(cy), unit(StrictMath.sqrt(sxx) / 0.4), unit(StrictMath.sqrt(syy) / 0.4), unit(elong), clip(elong * StrictMath.cos(2 * theta)), clip(elong * StrictMath.sin(2 * theta)));
        // gene 5: texture
        double gm = 0, ed = 0, vs = 0, ms = 0; int x0 = S, x1 = -1, y0 = S, y1 = -1; double dark = 0;
        for (int i = 0; i < S; i++) for (int j = 0; j < S; j++) { final int p = i * S + j; final double q = w[p]; gm += q * mag[p]; ed += q * (mag[p] > 0.1 ? 1 : 0); vs += q * (V[p] - mV) * (V[p] - mV); ms += q * (Sat[p] - mS) * (Sat[p] - mS); dark += q * (V[p] < 0.25 ? 1 : 0); if (q > 0.5) { x0 = Math.min(x0, j); x1 = Math.max(x1, j); y0 = Math.min(y0, i); y1 = Math.max(y1, i); } }
        gm /= W; ed /= W; vs = StrictMath.sqrt(vs / W); ms = StrictMath.sqrt(ms / W); dark /= W;
        final double fill = x1 >= x0 ? W / ((x1 - x0 + 1.0) * (y1 - y0 + 1.0)) : 0.5;
        double cg = 0, cw = 1e-6;                                                  // coarse edges, on 16 x 16
        for (int i = 2; i < S - 2; i += 2) for (int j = 2; j < S - 2; j += 2) { final int p = i * S + j; final double gx = Y[p + 2] - Y[p - 2], gy = Y[p + 2 * S] - Y[p - 2 * S]; cg += wd[p] * StrictMath.sqrt(gx * gx + gy * gy) / 2; cw += wd[p]; }
        cg /= cw;
        put(out, 40, unit(StrictMath.tanh(gm * 4)), unit(ed), unit(StrictMath.tanh(vs * 4)), unit(StrictMath.tanh(ms * 4)), unit(Math.min(1, fill)), unit(StrictMath.tanh(cg * 4)), clip(StrictMath.tanh(gm / (cg + 1e-3) - 1)), unit(dark));
        // genes 6 and 7: the quarters around the centre, and colour layout
        final double[] qv = new double[4], qs = new double[4], qe = new double[4], qw = new double[4];
        double rg = 0, by = 0, rgTop = 0, rgBot = 0, wTop = 1e-6, wBot = 1e-6, byL = 0, byR = 0, wL = 1e-6, wR = 1e-6;
        for (int i = 0; i < S; i++) for (int j = 0; j < S; j++) {
            final int p = i * S + j; final double q = w[p]; if (q <= 0) continue;
            final boolean right = (j + 0.5) / S >= cx, low = (i + 0.5) / S >= cy; final int qd = (low ? 2 : 0) + (right ? 1 : 0);
            qv[qd] += q * V[p]; qs[qd] += q * Sat[p]; qe[qd] += q * (mag[p] > 0.1 ? 1 : 0); qw[qd] += q;
            final double a = R[p] - G[p], b = B[p] - (R[p] + G[p]) / 2; rg += q * a; by += q * b;
            if (low) { rgBot += q * a; wBot += q; } else { rgTop += q * a; wTop += q; }
            if (right) { byR += q * b; wR += q; } else { byL += q * b; wL += q; }
        }
        for (int d = 0; d < 4; d++) { out[48 + d] = qw[d] > 0 ? clip((qv[d] / qw[d] - mV) * 3) : 0; out[52 + d] = qw[d] > 0 ? clip((qs[d] / qw[d] - mS) * 3) : 0; out[56 + d] = qw[d] > 0 ? clip((qe[d] / qw[d] - ed) * 3) : 0; }
        put(out, 60, clip(rg / W * 3), clip(by / W * 3), clip((rgTop / wTop - rgBot / wBot) * 3), clip((byL / wL - byR / wR) * 3));
        return out;
    }
    private static void put(float[] o, int at, float... v) { System.arraycopy(v, 0, o, at, v.length); }
    private static float median(float[] a, int n) { final float[] c = java.util.Arrays.copyOf(a, n); java.util.Arrays.sort(c); return c[n / 2]; }
}
