package com.jabir.dhikr;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.Process;

/** Listens and counts. Keeps running with the screen off or while other apps are open. */
public final class CounterService extends Service {
    static final String START = "start", STOP = "stop", ADD = "add";
    private static final int NOTE = 1;

    /** Which dhikr is being listened to now, 0 when not listening. */
    static volatile long active = 0;
    static volatile boolean micBlocked = false;

    private volatile Thread worker;
    private PowerManager.WakeLock wake;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent in, int flags, int startId) {
        String a = in == null ? STOP : in.getAction();
        if (START.equals(a)) begin(in.getLongExtra("id", 0));
        else if (ADD.equals(a) && active != 0) bump(active, false);
        else finish(null);
        return START_NOT_STICKY;
    }

    private void begin(final long id) {
        halt();
        active = id;
        micBlocked = false;
        Compat.channel(this);
        try {
            Compat.foreground(this, NOTE, note(id));
        } catch (RuntimeException e) {
            finish("Android did not allow the microphone. Open the app and press Listen again.");
            return;
        }
        final Voice v;
        try {
            v = Store.get(this).loadVoice(id);
        } catch (Exception e) {
            finish("Teach this dhikr first.");
            return;
        }
        v.limit *= 1 + 0.07f * Store.get(this).sens(id);
        if (wake == null) {
            wake = ((PowerManager) getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dhikr:listen");
            wake.setReferenceCounted(false);
        }
        wake.acquire(6 * 60 * 60 * 1000L);
        Thread t = new Thread(new Runnable() { public void run() { listen(id, v); } }, "listen");
        worker = t;
        t.start();
        MainActivity.changed();
    }

    static AudioRecord openMic() {
        int min = AudioRecord.getMinBufferSize(Features.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        // A 4 second buffer, so a busy phone cannot make the app lose sound.
        AudioRecord r = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Features.RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, Features.RATE * 2 * 4));
        if (r.getState() != AudioRecord.STATE_INITIALIZED) { r.release(); return null; }
        r.startRecording();
        if (r.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) { r.release(); return null; }
        return r;
    }

    private void listen(final long id, Voice v) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        final Thread me = Thread.currentThread();
        AudioRecord mic = null;
        String problem = null;
        try {
            mic = openMic();
            if (mic == null) { problem = "The microphone is busy in another app."; return; }
            final Matcher m = new Matcher(v.templates, v.scale, v.limit);
            Features f = new Features(v.peak, v.mean);
            final float[] level = {0};
            Features.Sink sink = new Features.Sink() {
                public void frame(float[] x, boolean speech, float l) {
                    level[0] = Math.max(level[0], l);
                    if (m.step(x, speech) != null && worker == me) bump(id, true);
                }
            };
            short[] buf = new short[1600];
            int silent = 0;
            while (worker == me) {
                int n = mic.read(buf, 0, buf.length);
                if (n < 0) { problem = "The microphone stopped. Press Listen to continue."; break; }
                boolean zero = true;
                for (int i = 0; i < n; i++) if (buf[i] != 0) { zero = false; break; }
                silent = zero ? silent + n : 0;
                // Android feeds pure zeros when a call or another app takes the microphone.
                boolean blocked = silent > Features.RATE * 2;
                if (blocked != micBlocked) { micBlocked = blocked; refresh(id); MainActivity.changed(); }
                f.push(buf, n, sink);
                MainActivity.level(level[0]);
                level[0] = 0;
            }
        } catch (RuntimeException e) {
            problem = "Listening stopped: " + e.getMessage();
        } finally {
            if (mic != null) { try { mic.stop(); } catch (RuntimeException ignored) { } mic.release(); }
            if (worker == me) finish(problem);
        }
    }

    private void bump(long id, boolean voice) {
        int n = Store.get(this).count(id, voice, 1), target = Store.get(this).target(id);
        if (target > 0 && n % target == 0) Compat.vibrate(this, 500);
        refresh(id);
        MainActivity.counted(id, n);
    }

    private void refresh(long id) {
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTE, note(id));
    }

    private Notification note(long id) {
        Store s = Store.get(this);
        int t = s.target(id);
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return Compat.builder(this)
                .setSmallIcon(R.drawable.ic_note)
                .setContentTitle(s.name(id) + ": " + s.round(id) + (t > 0 ? " of " + t : ""))
                .setContentText(micBlocked ? "Paused: another app is using the microphone" : "Listening and counting")
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(new Notification.Action.Builder(null, "Count one", act(ADD)).build())
                .addAction(new Notification.Action.Builder(null, "Stop", act(STOP)).build())
                .build();
    }

    private PendingIntent act(String a) {
        return PendingIntent.getService(this, a.hashCode(), new Intent(this, CounterService.class).setAction(a), PendingIntent.FLAG_IMMUTABLE);
    }

    private void halt() {
        Thread t = worker;
        worker = null;
        if (t != null && t != Thread.currentThread()) try { t.join(1500); } catch (InterruptedException ignored) { }
    }

    private void finish(String problem) {
        halt();
        active = 0;
        micBlocked = false;
        if (wake != null && wake.isHeld()) wake.release();
        stopForeground(true);
        stopSelf();
        MainActivity.changed();
        if (problem != null) MainActivity.message(problem);
    }

    @Override public void onDestroy() {
        halt();
        active = 0;
        if (wake != null && wake.isHeld()) wake.release();
        super.onDestroy();
    }
}
