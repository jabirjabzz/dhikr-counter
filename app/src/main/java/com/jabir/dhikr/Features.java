package com.jabir.dhikr;

/**
 * Turns 16 kHz mono audio into compact "sound fingerprints" (MFCC + delta), one every 16 ms.
 * Pure Java with no Android classes, so it can be tested on a computer.
 */
final class Features {
    static final int RATE = 16000, WIN = 512, HOP = 256, MEL = 24, CEP = 12, DIM = CEP * 2;
    private static final int DELTA = 2;

    private static final double[] HAMM = new double[WIN];
    private static final double[] COS = new double[WIN / 2], SIN = new double[WIN / 2];
    private static final double[][] FB = new double[MEL][WIN / 2 + 1];
    private static final double[][] DCT = new double[CEP][MEL];

    static {
        for (int i = 0; i < WIN; i++) HAMM[i] = 0.54 - 0.46 * Math.cos(2 * Math.PI * i / (WIN - 1));
        for (int i = 0; i < WIN / 2; i++) {
            COS[i] = Math.cos(2 * Math.PI * i / WIN);
            SIN[i] = -Math.sin(2 * Math.PI * i / WIN);
        }
        double lo = mel(120), hi = mel(6500);
        double[] p = new double[MEL + 2];
        for (int i = 0; i < p.length; i++) {
            double m = lo + (hi - lo) * i / (MEL + 1);
            p[i] = 700 * (Math.pow(10, m / 2595) - 1) * WIN / RATE;
        }
        for (int m = 0; m < MEL; m++)
            for (int k = 0; k <= WIN / 2; k++) {
                double up = (k - p[m]) / (p[m + 1] - p[m]), dn = (p[m + 2] - k) / (p[m + 2] - p[m + 1]);
                FB[m][k] = Math.max(0, Math.min(up, dn));
            }
        for (int c = 0; c < CEP; c++)
            for (int m = 0; m < MEL; m++)
                DCT[c][m] = Math.sqrt(2.0 / MEL) * Math.cos(Math.PI * (c + 1) * (m + 0.5) / MEL);
    }

    private static double mel(double f) { return 2595 * Math.log10(1 + f / 700); }

    /** sound: 0 = quiet, 1 = some sound, 2 = about as loud as your reciting voice. */
    interface Sink { void frame(float[] feat, int sound, float level); }

    // ---- streaming state ----
    private final short[] buf = new short[WIN];
    private int filled = 0;
    private final double[] re = new double[WIN], im = new double[WIN], melE = new double[MEL];
    private double peak, taughtPeak, noise = -1;
    private static final double LOUD = 0.02, LOW = 0.05, HEAR = 0.008, FALL = 0.97, NEAR = 0.3;
    private double near;
    private final double[] mean = new double[CEP];
    private final boolean adapt;
    private final double[][] ring = new double[2 * DELTA + 1][CEP];
    private final int[] ringSp = new int[2 * DELTA + 1];
    private final float[] ringLv = new float[2 * DELTA + 1];
    private long n = 0;
    private double[] bandNoise;
    private static final double FLOOR = 0.003, NB = 1.5;

    /** Live use: starts from the voice level and tone learnt in teaching, then adapts slowly. */
    Features(double startPeak, double[] startMean) {
        peak = taughtPeak = startPeak;
        System.arraycopy(startMean, 0, mean, 0, CEP);
        adapt = true;
    }

    /** Fixed level and tone, used on whole recordings. */
    private Features(double fixedPeak) { peak = fixedPeak; adapt = false; }

    void push(short[] pcm, int len, Sink out) {
        int i = 0;
        while (i < len) {
            int c = Math.min(WIN - filled, len - i);
            System.arraycopy(pcm, i, buf, filled, c);
            filled += c; i += c;
            if (filled == WIN) {
                frame(out);
                System.arraycopy(buf, HOP, buf, 0, WIN - HOP);
                filled = WIN - HOP;
            }
        }
    }

    private double melEnergies() {
        for (int i = 0; i < WIN; i++) {
            re[i] = (buf[i] - (i > 0 ? 0.95 * buf[i - 1] : 0)) * HAMM[i];
            im[i] = 0;
        }
        fft(re, im);
        double tot = 0;
        for (int m = 0; m < MEL; m++) {
            double s = 1;
            double[] f = FB[m];
            for (int k = 1; k <= WIN / 2; k++) if (f[k] > 0) s += f[k] * (re[k] * re[k] + im[k] * im[k]);
            melE[m] = s;
            tot += s;
        }
        return tot / MEL;
    }

    /** Average band energy of the self-test noise at loudness 1, used to match it to a voice level. */
    static double noiseGain() {
        Features p = new Features(1);
        java.util.Random r = new java.util.Random(3);
        double low = 0, sum = 0;
        for (int k = 0; k < 20; k++) {
            for (int i = 0; i < WIN; i++) { low = 0.96 * low + r.nextGaussian() * 0.28; p.buf[i] = (short) (1000 * (low + 0.25 * r.nextGaussian())); }
            sum += p.melEnergies() / 1e6 / 20;
        }
        return sum;
    }

    private static final int BLOCK = 94, BLOCKS = 4;
    private double[] smooth;
    private double[][] low;

    /** Background level per band = the quietest moment of the last 6 seconds, so speech is never taken for noise. */
    private void trackNoise() {
        if (smooth == null) { smooth = melE.clone(); low = new double[BLOCKS][]; }
        int b = (int) (n / BLOCK % BLOCKS);
        if (n % BLOCK == 0) low[b] = null;
        for (int m = 0; m < MEL; m++) smooth[m] += 0.25 * (melE[m] - smooth[m]);
        if (low[b] == null) low[b] = smooth.clone();
        for (int m = 0; m < MEL; m++) {
            low[b][m] = Math.min(low[b][m], smooth[m]);
            double lo = low[b][m];
            for (double[] x : low) if (x != null) lo = Math.min(lo, x[m]);
            bandNoise[m] = Math.min(lo * NB, peak * 0.05);
        }
    }

    private void frame(Sink out) {
        double e = melEnergies();
        if (noise < 0) noise = e;
        // Noise floor drops quickly and climbs slowly (about 1.5 dB a second).
        noise = e < noise ? 0.7 * noise + 0.3 * e : noise * 1.0055;
        if (adapt) {
            // Rise slowly (about a second to follow a louder voice), so a buzz, cough or knock cannot make
            // the app deaf to normal recitation afterwards.
            if (e > peak) peak = Math.min(e, peak * 1.035);
            else peak = Math.max(peak * 0.9985, Math.min(noise * 300, peak));
            // Never become so sensitive that room noise starts to look like a voice.
            peak = Math.max(peak, taughtPeak * LOW);
        }
        boolean speech = e > peak * HEAR, loud = e > peak * LOUD;

        // Steady background sound (fan, AC, road) is tracked per pitch band and removed.
        if (bandNoise == null) bandNoise = melE.clone();
        if (adapt) trackNoise();
        // Level of the repetition being said now, so soft and loud ones give the same fingerprint.
        near = Math.max(peak * NEAR, Math.min(peak, Math.max(e, near * FALL)));
        double floor = near * FLOOR;
        double[] c = ring[(int) (n % ring.length)];
        for (int k = 0; k < CEP; k++) {
            double s = 0;
            for (int m = 0; m < MEL; m++) s += DCT[k][m] * Math.log(Math.max(0, melE[m] - bandNoise[m]) + floor);
            c[k] = s;
        }
        if (adapt && speech) for (int k = 0; k < CEP; k++) mean[k] += 0.0015 * (c[k] - mean[k]);
        ringSp[(int) (n % ring.length)] = loud ? 2 : speech ? 1 : 0;
        ringLv[(int) (n % ring.length)] = (float) Math.min(1, Math.max(0, (Math.log10(e / 1e4)) / 6));
        n++;
        if (n < ring.length) return;

        int L = ring.length;
        int mid = (int) ((n - 1 - DELTA) % L);
        float[] f = new float[DIM];
        for (int k = 0; k < CEP; k++) {
            f[k] = (float) (ring[mid][k] - mean[k]);
            double d = 0;
            for (int j = 1; j <= DELTA; j++)
                d += j * (ring[(int) ((n - 1 - DELTA + j) % L)][k] - ring[(int) ((n - 1 - DELTA - j) % L)][k]);
            f[CEP + k] = (float) (d / 10);
        }
        out.frame(f, ringSp[mid], ringLv[mid]);
    }

    /** One whole recording, trimmed to the spoken part. */
    static final class Take {
        float[][] f;
        double peak;
        double[] mean = new double[CEP];
        double seconds() { return f.length * (double) HOP / RATE; }
    }

    /** Returns null when no clear speech was found. */
    static Take analyse(short[] pcm, int len) {
        Features probe = new Features(1);
        final java.util.ArrayList<Double> es = new java.util.ArrayList<>();
        final java.util.ArrayList<double[]> bands = new java.util.ArrayList<>();
        for (int p = 0; p + WIN <= len; p += HOP) {
            System.arraycopy(pcm, p, probe.buf, 0, WIN);
            es.add(probe.melEnergies());
            bands.add(probe.melE.clone());
        }
        if (es.size() < 12) return null;
        java.util.ArrayList<Double> sorted = new java.util.ArrayList<>(es);
        java.util.Collections.sort(sorted);
        double pk = sorted.get((int) (sorted.size() * 0.97)), lo = sorted.get((int) (sorted.size() * 0.05));
        if (pk < 3e5 || pk < lo * 8) return null;
        double th = Math.max(pk * 0.004, Math.min(lo * 5, pk * 0.1));
        // Keep the span between the first and last run of 4 loud frames.
        int a = -1, b = -1, run = 0;
        for (int i = 0; i < es.size(); i++) {
            run = es.get(i) > th ? run + 1 : 0;
            if (run >= 4) { if (a < 0) a = i - 3; b = i; }
        }
        if (a < 0 || b - a < 12) return null;

        final java.util.ArrayList<float[]> fs = new java.util.ArrayList<>();
        Features fixed = new Features(pk);
        fixed.bandNoise = new double[MEL];
        for (int m = 0; m < MEL; m++) {
            double[] v = new double[bands.size()];
            for (int i = 0; i < v.length; i++) v[i] = bands.get(i)[m];
            java.util.Arrays.sort(v);
            fixed.bandNoise[m] = Math.min(v[v.length / 10], pk * 0.05);
        }
        fixed.push(pcm, len, new Sink() {
            public void frame(float[] f, int s, float l) { fs.add(f); }
        });
        a = Math.max(0, a - DELTA);
        b = Math.min(fs.size() - 1, b - DELTA);
        if (b - a < 10) return null;
        Take t = new Take();
        t.peak = pk;
        t.f = new float[b - a + 1][];
        int cnt = 0;
        for (int i = a; i <= b; i++) {
            t.f[i - a] = fs.get(i);
            if (es.get(Math.min(es.size() - 1, i + DELTA)) > th) {
                cnt++;
                for (int k = 0; k < CEP; k++) t.mean[k] += fs.get(i)[k];
            }
        }
        for (int k = 0; k < CEP; k++) t.mean[k] /= Math.max(1, cnt);
        for (float[] f : t.f) for (int k = 0; k < CEP; k++) f[k] -= (float) t.mean[k];
        return t;
    }

    private static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            int h = len / 2, st = n / len;
            for (int i = 0; i < n; i += len)
                for (int k = 0; k < h; k++) {
                    double wr = COS[k * st], wi = SIN[k * st];
                    double xr = re[i + k + h] * wr - im[i + k + h] * wi, xi = re[i + k + h] * wi + im[i + k + h] * wr;
                    re[i + k + h] = re[i + k] - xr; im[i + k + h] = im[i + k] - xi;
                    re[i + k] += xr; im[i + k] += xi;
                }
        }
    }
}
