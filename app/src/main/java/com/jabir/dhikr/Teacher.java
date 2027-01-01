package com.jabir.dhikr;

import android.media.AudioRecord;

/** Records the phrase said ten times and learns it. Audio stays in memory unless the user saves it. */
final class Teacher {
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

    void clear() { cancel(); voice = null; pcm = new short[0]; len = 0; }

    Voice.Check check(int expected) {
        cancel();
        Voice.Check c = new Voice.Check();
        voice = Voice.learn(pcm, len, expected, c);
        if (c.heard == 0) voice = null;
        return c;
    }

    Voice voice() { return voice; }

    String saveRecording(android.content.Context c) { return len == 0 ? null : Compat.saveWav(c, pcm, len); }
}
