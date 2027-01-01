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

    /** Builds a voice from separate single recitations. */
    static Voice fromTakes(List<Features.Take> takes) {
        Voice v = new Voice();
        double lp = 0;
        for (Features.Take t : takes) {
            v.templates.add(t.f);
            lp += Math.log(t.peak);
            for (int k = 0; k < Features.CEP; k++) v.mean[k] += t.mean[k] / takes.size();
        }
        v.peak = Math.exp(lp / takes.size());
        v.rescale();
        // First guess, replaced by the ten-times check.
        double worst = 0;
        for (int i = 0; i < takes.size(); i++) {
            double best = 9;
            for (int j = 0; j < takes.size(); j++)
                if (i != j) best = Math.min(best, distance(takes.get(i).f, takes.get(j).f, v.scale));
            if (best < 9) worst = Math.max(worst, best);
        }
        v.limit = (float) Math.max(0.55, Math.min(0.85, worst * 1.35));
        return v;
    }

    private void rescale() {
        double[] s = new double[Features.DIM];
        int n = 0;
        for (float[][] t : templates) for (float[] f : t) { n++; for (int k = 0; k < s.length; k++) s[k] += f[k] * f[k]; }
        for (int k = 0; k < s.length; k++) scale[k] = (float) (1 / Math.sqrt(s[k] / n + 1e-6));
    }

    static double distance(float[][] a, float[][] b, float[] scale) {
        Matcher m = new Matcher(java.util.Collections.singletonList(b), scale, 99);
        double best = 9;
        // Pad so that the whole of b can be matched anywhere in a.
        for (float[] f : a) { m.step(f, true); best = Math.min(best, m.lastEndCost()); }
        return best;
    }

    static final class Check {
        int heard;
        boolean exact;
        double seconds;
    }

    /**
     * Listens to a recording where the phrase was said a known number of times, picks the strictness that
     * gives exactly that number, and also learns from how it sounded at normal speed.
     */
    Check calibrate(short[] pcm, int len, int expected) {
        List<float[]> f = new ArrayList<>();
        List<Boolean> sp = new ArrayList<>();
        stream(pcm, len, f, sp);
        tune(f, sp, expected);
        List<Matcher.Hit> hits = run(f, sp, limit);
        if (hits.size() == expected && expected >= 4) {
            // Learn three examples at natural speed, then tune again.
            while (templates.size() > 3) templates.remove(templates.size() - 1);
            int[] pick = {expected / 4, expected / 2, expected * 3 / 4};
            for (int p : pick) {
                Matcher.Hit h = hits.get(p);
                int a = (int) Math.max(0, h.start), b = (int) Math.min(f.size() - 1, h.end);
                if (b - a < 10) continue;
                float[][] t = new float[b - a + 1][];
                for (int i = a; i <= b; i++) t[i - a] = f.get(i).clone();
                templates.add(t);
                if (p != pick[1]) templates.add(faster(t));
            }
            rescale();
            tune(f, sp, expected);
        }
        Check c = new Check();
        c.heard = run(f, sp, limit).size();
        c.exact = c.heard == expected;
        c.seconds = f.size() * (double) Features.HOP / Features.RATE;
        return c;
    }

    private void stream(short[] pcm, int len, final List<float[]> f, final List<Boolean> sp) {
        new Features(peak, mean).push(pcm, len, new Features.Sink() {
            public void frame(float[] x, boolean s, float l) { f.add(x); sp.add(s); }
        });
    }

    private void tune(List<float[]> f, List<Boolean> sp, int expected) {
        float lo = -1, hi = -1, near = limit;
        int nearErr = 9999;
        double worst = 0;
        for (float e = 0.30f; e <= 1.0f; e += 0.035f) {
            List<Matcher.Hit> h = run(f, sp, e);
            int err = Math.abs(h.size() - expected);
            if (err < nearErr) { nearErr = err; near = e; }
            if (err == 0) {
                if (lo < 0) { lo = e; for (Matcher.Hit x : h) worst = Math.max(worst, x.cost); }
                hi = e;
            } else if (lo >= 0) break;
        }
        // Leave room above the weakest true match, but do not become so loose that other words count.
        limit = lo < 0 ? near : (float) Math.min(Math.min(hi, 0.80), Math.max(worst * 1.15, lo));
        if (lo >= 0 && limit < lo) limit = lo;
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

    private List<Matcher.Hit> run(List<float[]> f, List<Boolean> sp, float lim) {
        Matcher m = new Matcher(templates, scale, lim);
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
