package com.jabir.dhikr;

import java.io.*;
import java.util.ArrayList;
import java.util.List;

/** What the app has learnt about how you say one dhikr. No audio is kept, only fingerprints. */
final class Voice {
    final List<float[][]> templates = new ArrayList<>();
    double peak;
    double[] mean = new double[Features.CEP];
    float[] scale = new float[Features.DIM];
    float limit;

    private void rescale() {
        double[] s = new double[Features.DIM];
        int n = 0;
        for (float[][] t : templates) for (float[] f : t) { n++; for (int k = 0; k < s.length; k++) s[k] += f[k] * f[k]; }
        for (int k = 0; k < s.length; k++) scale[k] = (float) (1 / Math.sqrt(s[k] / n + 1e-6));
    }

    static final class Check {
        int heard;
        boolean exact;
        double seconds;
    }

    /**
     * Learns a phrase from one recording where it was said several times at natural speed.
     * Nobody has to mark where each repetition starts: the app tries many pieces of the recording as the
     * example and keeps the one that repeats exactly the expected number of times and leaves least speech over.
     * Returns null when there was no clear speech.
     */
    static Voice learn(short[] pcm, int len, int expected, Check out) {
        Features.Take all = Features.analyse(pcm, len);
        if (all == null) return null;
        Voice v = new Voice();
        v.peak = all.peak;
        v.mean = all.mean;
        final List<float[]> f = new ArrayList<>();
        final List<Integer> sp = new ArrayList<>();
        v.stream(pcm, len, f, sp);
        out.seconds = f.size() * (double) Features.HOP / Features.RATE;
        v.templates.add(f.toArray(new float[0][]));
        v.rescale();
        v.templates.clear();

        // Also try nearby numbers, because it is easy to lose count while teaching.
        // Each number is searched on its own processor core, which keeps the wait short.
        final int[] numbers = {expected, expected - 1, expected + 1, expected - 2, expected + 2};
        final Find[] results = new Find[numbers.length];
        Thread[] work = new Thread[numbers.length];
        final float[] sc = v.scale;
        for (int i = 0; i < numbers.length; i++) {
            final int q = i;
            work[i] = new Thread(new Runnable() { public void run() { if (numbers[q] >= 3) results[q] = search(f, sp, sc, numbers[q]); } });
            work[i].start();
        }
        Find best = null;
        for (int i = 0; i < numbers.length; i++) {
            try { work[i].join(); } catch (InterruptedException e) { return null; }
            Find x = results[i];
            if (x == null) continue;
            x.room -= i == 0 ? 0 : EXPECT;
            if (best == null || x.room > best.room) best = x;
        }
        if (best == null) { out.heard = 0; return v; }
        v.adopt(f, best.hits);
        double weak = v.spread(f, best.hits);
        v.limit = (float) Math.max(LEAST, Math.min(CAP, weak * (1 + AIM * Math.max(0.1, best.high - 1))));
        // Too loose if it finds extra ones here, but never stricter than your own weakest repetition needs.
        while (v.limit > weak * 1.01 && v.run(f, sp, v.limit).size() > best.hits.size()) v.limit -= 0.015f;
        if (v.templates.size() > 0) v.proof(pcm, len, weak * 0.9);
        out.heard = v.run(f, sp, v.limit).size();
        out.exact = out.heard == expected;
        return v;
    }

    private static final class Find { List<Matcher.Hit> hits; double score, room, high; }

    private static Find search(List<float[]> f, List<Integer> sp, float[] scale, int n) {
        int a = 0, b = sp.size() - 1;
        while (a < b && sp.get(a) == 0) a++;
        while (b > a && sp.get(b) == 0) b--;
        if (a < 0 || b - a < 10 * n) return null;
        double period = (b - a) / (double) n;
        // Long phrases are searched at a coarser time step to stay quick.
        int step = (int) Math.max(1, Math.floor(period / 32));
        List<float[]> g = new ArrayList<>();
        List<Integer> gs = new ArrayList<>();
        int speech = 0;
        for (int i = 0; i + step <= f.size(); i += step) {
            float[] m = new float[Features.DIM];
            int s = 0, loud = 0;
            for (int j = 0; j < step; j++) { if (sp.get(i + j) > 0) s++; if (sp.get(i + j) > 1) loud++; for (int k = 0; k < m.length; k++) m[k] += f.get(i + j)[k] / step; }
            g.add(m);
            gs.add(loud * 2 >= step ? 2 : s * 2 >= step ? 1 : 0);
            if (s * 2 >= step) speech++;
        }
        double p = period / step, a0 = a / (double) step;
        List<Find> found = new ArrayList<>(), part = new ArrayList<>();
        for (int rep : new int[]{n / 4, n / 2, n * 3 / 4})
            for (double size : new double[]{0.6, 0.7, 0.8, 0.9, 1.0, 1.08})
                for (double off = -0.5; off < 0.5; off += 0.125) {
                    int s = (int) Math.round(a0 + (rep + off) * p), l = (int) Math.round(size * p);
                    if (s < 0 || l < 8 || s + l > g.size()) continue;
                    List<float[][]> one = new ArrayList<>();
                    one.add(g.subList(s, s + l).toArray(new float[0][]));
                    for (float lim = 0.45f; lim <= 1.0f; lim += 0.05f) {
                        List<Matcher.Hit> h = run(one, scale, g, gs, lim);
                        if (h.size() > n) break;
                        if (h.size() < n) {
                            if (GROW > 0 && h.size() >= 3 && lim > 0.64f) part.add(rate(h, n, gs, speech, a0, b / (double) step, p));
                            continue;
                        }
                        Find r = rate(h, n, gs, speech, a0, b / (double) step, p);
                        found.add(r);
                        break;
                    }
                }
        java.util.Comparator<Find> byScore = new java.util.Comparator<Find>() {
            public int compare(Find x, Find y) { return Double.compare(x.score, y.score); }
        };
        // People say a phrase long and short, soft and loud, so one example rarely fits all ten. Start from the
        // ones that are alike and use them to find the others, round by round.
        java.util.Collections.sort(part, byScore);
        List<Find> seeds = new ArrayList<>();
        for (Find r : part) {
            if (seeds.size() >= GROW) break;
            boolean same = false;
            for (Find t : seeds) if (alike(t, r, p)) same = true;
            if (same) continue;
            seeds.add(r);
            List<Matcher.Hit> have = r.hits;
            for (int round = 0; round < 5 && have.size() < n; round++) {
                Voice v = new Voice();
                v.scale = scale.clone();
                v.adopt(g, have);
                List<Matcher.Hit> more = null;
                for (float lim = 0.55f; lim <= 1.06f; lim += 0.05f) {
                    List<Matcher.Hit> h = v.run(g, gs, lim);
                    if (h.size() > n) break;
                    if (h.size() > have.size() && (more == null || h.size() > more.size())) more = h;
                }
                if (more == null) break;
                have = more;
            }
            if (have.size() == n) found.add(rate(have, n, gs, speech, a0, b / (double) step, p));
        }
        java.util.Collections.sort(found, byScore);
        // Compare the best few fully: a good example leaves a wide gap between your weakest
        // repetition and the point where something else would start to count.
        Find best = null;
        List<Find> tried = new ArrayList<>();
        for (Find r : found) {
            boolean same = false;
            for (Find t : tried) if (alike(t, r, p)) same = true;
            if (same) continue;
            tried.add(r);
            Voice v = new Voice();
            v.scale = scale.clone();
            v.adopt(g, r.hits);
            double weak = v.spread(g, r.hits), top = 0;
            for (double e = weak; e < weak * 1.7; e += weak * 0.05) {
                int c = v.run(g, gs, (float) e).size();
                if (c == n) top = e; else if (c > n) break;
            }
            r.high = Math.max(1, top / weak);
            r.room = r.high - r.score * SC;
            if (top > 0 && (best == null || r.room > best.room)) best = r;
            if (tried.size() >= TRY) break;
        }
        if (best != null) for (Matcher.Hit x : best.hits) { x.start *= step; x.end = x.end * step + step - 1; }
        return best;
    }

    private static boolean alike(Find x, Find y, double p) {
        if (x.hits.size() != y.hits.size()) return false;
        double d = 0;
        for (int i = 0; i < x.hits.size(); i++) d += Math.abs(x.hits.get(i).start - y.hits.get(i).start) + Math.abs(x.hits.get(i).end - y.hits.get(i).end);
        return d < p / 10 * x.hits.size();
    }

    /** Lower is better: alike, nothing left over, and starting and ending where the speech does. */
    private static Find rate(List<Matcher.Hit> h, int n, List<Integer> gs, int speech, double a0, double b0, double p) {
        int m = h.size(), left = speech;
        double cost = 0, mean = 0, var = 0;
        for (Matcher.Hit x : h) {
            cost += x.cost / m;
            mean += (x.end - x.start + 1) / (double) m;
            for (long i = x.start; i <= x.end && i < gs.size(); i++) if (i >= 0 && gs.get((int) i) > 0) left--;
        }
        for (Matcher.Hit x : h) var += Math.pow((x.end - x.start + 1) / mean - 1, 2) / m;
        Find r = new Find();
        r.hits = h;
        r.score = cost + LEFT * left / Math.max(1, speech) + VARY * Math.sqrt(var);
        if (m == n) r.score += EDGE * (Math.abs(h.get(0).start - a0) + Math.abs(h.get(n - 1).end - b0)) / p;
        return r;
    }

    private static final double LEAST = 0.84;
    private static final int GROW = 5;
    private static final double VARY = 0.1;

    /** Keeps the repetitions that were found as examples, plus quicker copies of some of them. */
    private void adopt(List<float[]> f, List<Matcher.Hit> hits) {
        List<float[][]> all = new ArrayList<>();
        for (Matcher.Hit h : hits) {
            int a = (int) Math.max(0, h.start), b = (int) Math.min(f.size() - 1, h.end);
            float[][] t = new float[b - a + 1][];
            for (int i = a; i <= b; i++) t[i - a] = f.get(i).clone();
            all.add(t);
        }
        weigh(all);
        templates.clear();
        templates.addAll(all);
        for (int i = 1; i < all.size(); i += 3) templates.add(faster(all.get(i)));
    }

    /**
     * Gives more weight to the sound features that stay the same every time you say the phrase,
     * and less to those that change from one repetition to the next.
     */
    private void weigh(List<float[][]> all) {
        double[] within = new double[Features.DIM];
        int n = 0;
        for (int x = 0; x + 1 < all.size(); x++) {
            float[][] a = all.get(x), b = all.get(x + 1);
            double[][] d = new double[a.length][b.length];
            for (int i = 0; i < a.length; i++) for (int j = 0; j < b.length; j++) {
                double e = 0;
                for (int k = 0; k < Features.DIM; k++) { double z = (a[i][k] - b[j][k]) * scale[k]; e += z * z; }
                double p = i == 0 && j == 0 ? 0 : 1e18;
                if (i > 0) p = Math.min(p, d[i - 1][j] + 1);
                if (j > 0) p = Math.min(p, d[i][j - 1] + 1);
                if (i > 0 && j > 0) p = Math.min(p, d[i - 1][j - 1]);
                d[i][j] = p + e;
            }
            int i = a.length - 1, j = b.length - 1;
            while (i > 0 && j > 0) {
                for (int k = 0; k < Features.DIM; k++) { double z = (a[i][k] - b[j][k]) * scale[k]; within[k] += z * z / 2; }
                n++;
                double q = d[i - 1][j - 1], u = d[i - 1][j] + 1, l = d[i][j - 1] + 1;
                if (q <= u && q <= l) { i--; j--; } else if (u < l) i--; else j--;
            }
        }
        double sum = 0;
        double[] w = new double[Features.DIM];
        for (int k = 0; k < w.length; k++) { w[k] = Math.pow(within[k] / Math.max(1, n) + 0.05, -WP / 2); sum += w[k] * w[k]; }
        for (int k = 0; k < w.length; k++) scale[k] *= (float) (w[k] / Math.sqrt(sum / w.length));
    }

    private static final double AIM = 0.4, SC = 0.5;
    private static final int TRY = 3;
    private static final double EDGE = 0.05;
    private static final double LEFT = 0.6, EXPECT = 0.6, CAP = 0.86, WP = 1;

    /**
     * Self-test after teaching: room-like noise and the recording played backwards must never count.
     * If something does, this voice is made stricter, step by step.
     */
    private void proof(short[] pcm, int len, double least) {
        int n = Features.RATE * 24, back = Math.min(len, Features.RATE * 16);
        short[] bad = new short[n + back];
        double loud = Math.sqrt(peak / Features.noiseGain());
        java.util.Random r = new java.util.Random(7);
        double low = 0, swell = 0;
        for (int i = 0; i < n; i++) {
            // Rumble and hiss that swell like distant talk, in three loudness steps.
            low = 0.96 * low + r.nextGaussian() * 0.28;
            if (i % 2400 == 0) swell = 0.15 + r.nextDouble();
            double level = i < n / 3 ? 0.3 : i < n * 2 / 3 ? 0.6 : 1;
            bad[i] = clip((low + 0.25 * r.nextGaussian()) * swell * level * loud);
        }
        for (int i = 0; i < back; i++) bad[n + i] = pcm[back - 1 - i];
        List<float[]> f = new ArrayList<>();
        List<Integer> sp = new ArrayList<>();
        stream(bad, bad.length, f, sp);
        while (limit > Math.max(0.55, least) && counts(f, sp) > 0) limit -= 0.02f;
    }

    private static short clip(double x) { return (short) Math.max(-32000, Math.min(32000, x)); }

    private int counts(List<float[]> f, List<Integer> sp) {
        Matcher m = new Matcher(templates, scale, limit);
        int c = 0;
        for (int i = 0; i < f.size(); i++) if (m.step(f.get(i), sp.get(i)) != null) c++;
        return c;
    }

    private void stream(short[] pcm, int len, final List<float[]> f, final List<Integer> sp) {
        new Features(peak, mean).push(pcm, len, new Features.Sink() {
            public void frame(float[] x, int s, float l) { f.add(x); sp.add(s); }
        });
    }

    /** How far your weakest repetition is from the others (ignoring one odd one). */
    private double spread(List<float[]> f, List<Matcher.Hit> hits) {
        int n = hits.size();
        double[] own = new double[n];
        for (int i = 0; i < n; i++) {
            List<float[][]> rest = new ArrayList<>(templates.subList(0, n));
            rest.remove(i);
            Matcher m = new Matcher(rest, scale, 0, 0);
            own[i] = 9;
            int a = (int) Math.max(0, hits.get(i).start - 4), b = (int) Math.min(f.size() - 1, hits.get(i).end + 4);
            for (int j = a; j <= b; j++) { m.step(f.get(j), 2); own[i] = Math.min(own[i], m.lastEndCost()); }
        }
        java.util.Arrays.sort(own);
        return own[Math.max(0, n - 2)];
    }

    private static final double TEMPO = 0.8;

    /** Adds a sped-up copy of an example, so quick recitation still matches. */
    private static float[][] faster(float[][] a) {
        int n = Math.max(8, (int) Math.round(a.length * TEMPO));
        float[][] o = new float[n][Features.DIM];
        for (int i = 0; i < n; i++) {
            double p = i * (a.length - 1.0) / (n - 1);
            int k = Math.min(a.length - 2, (int) p);
            float w = (float) (p - k);
            for (int j = 0; j < Features.DIM; j++) {
                o[i][j] = a[k][j] * (1 - w) + a[k + 1][j] * w;
                if (j >= Features.CEP) o[i][j] /= (float) Math.sqrt(TEMPO);
            }
        }
        return o;
    }

    private List<Matcher.Hit> run(List<float[]> f, List<Integer> sp, float lim) { return run(templates, scale, f, sp, lim); }

    private static List<Matcher.Hit> run(List<float[][]> templates, float[] scale, List<float[]> f, List<Integer> sp, float lim) {
        Matcher m = new Matcher(templates, scale, lim, 0);
        List<Matcher.Hit> out = new ArrayList<>();
        for (int i = 0; i < f.size(); i++) { Matcher.Hit h = m.step(f.get(i), sp.get(i)); if (h != null) out.add(h); }
        for (int i = 0; i < 80; i++) { Matcher.Hit h = m.idle(); if (h != null) out.add(h); }
        return out;
    }

    void write(OutputStream os) throws IOException {
        DataOutputStream d = new DataOutputStream(new BufferedOutputStream(os));
        d.writeInt(1);
        d.writeDouble(peak);
        for (double x : mean) d.writeDouble(x);
        for (float x : scale) d.writeFloat(x);
        d.writeFloat(limit);
        d.writeInt(templates.size());
        for (float[][] t : templates) { d.writeInt(t.length); for (float[] f : t) for (float x : f) d.writeFloat(x); }
        d.flush();
    }

    static Voice read(InputStream is) throws IOException {
        DataInputStream d = new DataInputStream(new BufferedInputStream(is));
        if (d.readInt() != 1) throw new IOException("unknown version");
        Voice v = new Voice();
        v.peak = d.readDouble();
        for (int i = 0; i < v.mean.length; i++) v.mean[i] = d.readDouble();
        for (int i = 0; i < v.scale.length; i++) v.scale[i] = d.readFloat();
        v.limit = d.readFloat();
        int n = d.readInt();
        for (int k = 0; k < n; k++) {
            float[][] t = new float[d.readInt()][Features.DIM];
            for (float[] f : t) for (int i = 0; i < f.length; i++) f[i] = d.readFloat();
            v.templates.add(t);
        }
        return v;
    }
}
