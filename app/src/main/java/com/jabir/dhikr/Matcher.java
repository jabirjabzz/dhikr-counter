package com.jabir.dhikr;

import java.util.Arrays;
import java.util.List;

/**
 * Finds every repetition of a phrase in a never-ending stream, with or without pauses between them.
 * Method: streaming subsequence dynamic time warping. Each repetition may be 3x slower to 2x faster
 * than the taught one, and two counted repetitions can never overlap.
 */
final class Matcher {
    static final class Hit { long start, end; float cost, back; }

    private static final float INF = 1e9f;
    /** Extra tolerance while the counting is in a steady rhythm. */
    private static final float RHYTHM = 1.12f;
    /** Small cost for speeding up, and the shortest match allowed compared with the example. */
    private static final float SKIP = 0.06f, MIN_LEN = 0.7f;
    private static final float BET = 0.95f;
    private final int LIVE;
    private static final float SURE = 0.82f;
    /** Taught examples, and after them up to LIVE recent clear repetitions from this session. */
    private int K;
    private final int taught, anti;
    private final float[] backs = new float[2048], owns = new float[2048];
    private static final float TIE = 1.1f, SURE_BACK = 0.74f;
    /** A real repetition must fit this much better than the backwards examples. */
    private static final float ORDER = 0.82f;
    private int learnt = 0;
    private final float[][] heard = new float[2048][];
    private final float[][][] tpl;
    private final float limit;
    private final float[] scale;
    // cost/start for the last 4 stream frames: [template][age slot][position]
    private final float[][][] d, c;
    private final long[][][] s;
    private long t = 0, blockedTo = -1;
    private Hit cand;
    private int candLen;
    private boolean ended = false;
    private float lastEnd = 9;
    private final byte[] speech = new byte[4096];
    private final float[] q = new float[Features.DIM];
    // rhythm of the last counts, used to recover a weak one in the middle of a steady run
    private final long[] ends = new long[4];
    private int nEnds = 0;

    Matcher(List<float[][]> templates, float[] scale, float limit) { this(templates, scale, limit, 4); }

    Matcher(List<float[][]> templates, float[] scale, float limit, int follow) {
        LIVE = follow;
        K = taught = templates.size();
        anti = taught + LIVE;
        int M = anti + Math.min(3, taught);
        tpl = new float[M][][];
        d = new float[M][4][]; c = new float[M][4][]; s = new long[M][4][];
        for (int k = 0; k < K; k++) {
            float[][] a = templates.get(k);
            tpl[k] = new float[a.length][Features.DIM];
            for (int i = 0; i < a.length; i++) for (int j = 0; j < Features.DIM; j++) tpl[k][i][j] = a[i][j] * scale[j];
            blank(k);
        }
        // The same examples played backwards: speech sounds in a wrong order. Noise and other talk fit these
        // about as well as the real ones, your dhikr does not.
        for (int k = anti; k < M; k++) {
            float[][] a = tpl[(k - anti) * taught / (M - anti)];
            tpl[k] = new float[a.length][Features.DIM];
            for (int i = 0; i < a.length; i++) for (int j = 0; j < Features.DIM; j++)
                tpl[k][i][j] = j < Features.CEP ? a[a.length - 1 - i][j] : -a[a.length - 1 - i][j];
            blank(k);
        }
        this.scale = scale;
        this.limit = limit;
    }

    private void blank(int k) {
        int n = tpl[k].length + 1;
        for (int g = 0; g < 4; g++) {
            d[k][g] = new float[n]; c[k][g] = new float[n]; s[k][g] = new long[n];
            Arrays.fill(d[k][g], INF);
            Arrays.fill(c[k][g], INF);
        }
    }

    /** Learns from a clear repetition, so the app follows your speed and the room as you go on. */
    private void learn(Hit h) {
        int n = (int) (h.end - h.start + 1);
        if (LIVE == 0 || h.cost > limit * SURE || h.cost > h.back * SURE_BACK || n < 8 || t - h.start >= heard.length) return;
        int k = taught + learnt++ % LIVE;
        tpl[k] = new float[n][];
        for (int i = 0; i < n; i++) {
            tpl[k][i] = heard[(int) ((h.start + i) % heard.length)];
            if (tpl[k][i] == null) tpl[k][i] = new float[Features.DIM];
        }
        blank(k);
        K = Math.max(K, k + 1);
    }

    float lastEndCost() { return lastEnd; }

    /** Feed one frame. Returns a hit when a repetition has just been confirmed, otherwise null. */
    Hit step(float[] f, int sound) {
        speech[(int) (t % speech.length)] = (byte) sound;
        for (int j = 0; j < q.length; j++) q[j] = f[j] * scale[j];
        heard[(int) (t % heard.length)] = q.clone();
        int now = (int) (t & 3), p1 = (int) ((t + 3) & 3), p2 = (int) ((t + 2) & 3), p3 = (int) ((t + 1) & 3);
        lastEnd = 9;
        float lim = inRhythm() ? limit * RHYTHM : limit;

        float back = 9, own = 9;
        for (int k = 0; k < tpl.length; k++) {
            if (tpl[k] == null) continue;
            float[][] T = tpl[k];
            int L = T.length;
            float[] D = d[k][now], D1 = d[k][p1], D2 = d[k][p2], D3 = d[k][p3];
            float[] C = c[k][now], C1 = c[k][p1], C2 = c[k][p2];
            long[] S = s[k][now], S1 = s[k][p1], S2 = s[k][p2], S3 = s[k][p3];
            for (int i = 1; i <= L; i++) {
                float[] x = T[i - 1];
                float e = 0;
                for (int j = 0; j < x.length; j++) { float z = x[j] - q[j]; e += z * z; }
                C[i] = (float) Math.sqrt(e / x.length);
            }
            D[0] = 0; S[0] = t + 1;
            for (int i = 1; i <= L; i++) {
                float best = D1[i - 1] >= INF ? INF : D1[i - 1] + C[i];
                long st = i == 1 ? t : S1[i - 1];
                if (i == 1) best = C[1];
                if (t > 1 && D2[i - 1] < INF && i > 1) {
                    float v = D2[i - 1] + (C1[i] + C[i]) / 2 + 0.03f;
                    if (v < best) { best = v; st = S2[i - 1]; }
                }
                if (t > 2 && D3[i - 1] < INF && i > 1) {
                    float v = D3[i - 1] + (C2[i] + C1[i] + C[i]) / 3 + 0.08f;
                    if (v < best) { best = v; st = S3[i - 1]; }
                }
                if (i > 2 && D1[i - 2] < INF) {
                    float v = D1[i - 2] + C[i - 1] + C[i] + SKIP;
                    if (v < best) { best = v; st = S1[i - 2]; }
                }
                if (st <= blockedTo) best = INF;
                D[i] = best; S[i] = st;
            }
            float cost = D[L] / L;
            if (k >= anti) { back = Math.min(back, cost); continue; }
            if (k < taught) own = Math.min(own, cost);
            if (cost < lastEnd) lastEnd = cost;
            if (cost <= lim && (cand == null || cost < cand.cost) && t - S[L] >= MIN_LEN * L && voiced(S[L], t)) {
                if (cand == null) cand = new Hit();
                cand.start = S[L]; cand.end = t; cand.cost = cost;
                candLen = (int) (t - S[L] + 1);
            }
        }
        backs[(int) (t % backs.length)] = back;
        owns[(int) (t % owns.length)] = own;
        t++;
        return settle();
    }

    /** Lets a pending match settle when the audio has ended. */
    Hit idle() { ended = true; t++; return settle(); }

    private Hit settle() {
        // Wait briefly in case an even better alignment ends a moment later.
        if (cand == null || t - 1 - cand.end < Math.max(6, Math.min(25, candLen / 5))) return null;
        if (!ended && betterComing()) return null;
        Hit h = cand;
        cand = null;
        // The next repetition may begin only after this one (tiny overlap allowed for run-together speech).
        blockedTo = h.end - Math.max(2, candLen / 10);
        for (int k = 0; k < tpl.length; k++) if (tpl[k] != null) for (int g = 0; g < 4; g++)
            for (int i = 1; i < d[k][g].length; i++) if (s[k][g][i] <= blockedTo) d[k][g][i] = INF;
        h.back = 9;
        float own = 9;
        long len = h.end - h.start + 1;
        for (long i = Math.max(0, h.end - len / 3); i < Math.min(t, h.end + len / 3); i++) {
            h.back = Math.min(h.back, backs[(int) (i % backs.length)]);
            own = Math.min(own, owns[(int) (i % owns.length)]);
        }
        // What was learnt while listening may help, but never decides alone. Otherwise one false count
        // could teach the app a noise, and it would go on counting that noise.
        if (!ended && own > limit * TIE) return null;
        if (!ended && h.cost > h.back * ORDER) return null;
        learn(h);
        ends[nEnds++ % ends.length] = h.end;
        return h;
    }

    /** True while a clearly better match that overlaps the waiting one is still being heard. */
    private boolean betterComing() {
        if (t - 1 - cand.end > candLen) return false;
        int g = (int) ((t - 1) & 3);
        for (int k = 0; k < K; k++) {
            int L = tpl[k].length;
            for (int i = (int) (L * 0.4f); i <= L; i++)
                if (d[k][g][i] < i * cand.cost * BET && s[k][g][i] <= cand.end - candLen * 0.2f && s[k][g][i] > blockedTo) return true;
        }
        return false;
    }

    private boolean inRhythm() {
        if (nEnds < 4) return false;
        long a = ends[nEnds % 4], b = ends[(nEnds + 1) % 4], x = ends[(nEnds + 2) % 4], y = ends[(nEnds + 3) % 4];
        double g1 = b - a, g2 = x - b, g3 = y - x, m = (g1 + g2 + g3) / 3;
        return t - y < 3 * m && Math.abs(g1 - m) < 0.3 * m && Math.abs(g2 - m) < 0.3 * m && Math.abs(g3 - m) < 0.3 * m;
    }

    private boolean voiced(long a, long b) {
        int n = 0, v = 0, loud = 0;
        for (long i = Math.max(a, b - speech.length + 1); i <= b; i++) { n++; int x = speech[(int) (i % speech.length)]; if (x > 0) v++; if (x > 1) loud++; }
        return n > 0 && v >= 0.4 * n && loud >= 0.2 * n;
    }
}
