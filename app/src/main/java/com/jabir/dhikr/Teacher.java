package com.jabir.dhikr;

import android.media.AudioRecord;

import java.util.ArrayList;
import java.util.List;

/** Records the teaching steps: three single recitations, then ten in a row. Audio stays in memory only. */
final class Teacher {
    private final List<Features.Take> takes = new ArrayList<>();
    private Voice voice;
    private short[] pcm = new short[0];
    private int len;
    private volatile Thread rec;
    private volatile boolean on;

    boolean start(final int maxSeconds) {
        cancel();
        final AudioRecord mic = CounterService.openMic();
        if (mic == null) return false;
        len = 0;
        on = true;
        rec = new Thread(new Runnable() {
            public void run() {
                short[] b = new short[1600];
                pcm = new short[Features.RATE * 20];
                while (on && len < maxSeconds * Features.RATE) {
                    int n = mic.read(b, 0, b.length);
                    if (n <= 0) break;
                    if (len + n > pcm.length) pcm = java.util.Arrays.copyOf(pcm, pcm.length * 2);
                    System.arraycopy(b, 0, pcm, len, n);
                    len += n;
                    double e = 0;
                    for (int i = 0; i < n; i++) e += (double) b[i] * b[i];
                    MainActivity.level((float) Math.min(1, Math.max(0, (Math.log10(e / n + 1) - 2) / 5)));
                }
                try { mic.stop(); } catch (RuntimeException ignored) { }
                mic.release();
            }
        }, "teach");
        rec.start();
        return true;
    }

    void cancel() {
        on = false;
        Thread t = rec;
        rec = null;
        if (t != null) try { t.join(1500); } catch (InterruptedException ignored) { }
    }

    void clear() { cancel(); takes.clear(); voice = null; pcm = new short[0]; len = 0; }

    /** Finishes one single recitation. Returns how many good ones we have, or -1 if it was not clear. */
    int take() {
        cancel();
        Features.Take t = Features.analyse(pcm, len);
        if (t == null || t.seconds() < 0.3 || t.seconds() > 25) return -1;
        takes.add(t);
        if (takes.size() == 3) voice = Voice.fromTakes(takes);
        return takes.size();
    }

    boolean ready() { return voice != null; }

    /** Finishes the ten-in-a-row check. */
    Voice.Check check(int expected) {
        cancel();
        voice = Voice.fromTakes(takes);
        return voice.calibrate(pcm, len, expected);
    }

    Voice voice() { return voice; }
}
