package com.jabir.dhikr;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.MediaStore;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** The few calls that differ between Android versions. */
final class Compat {
    private static final String CH = "listening";

    static void channel(Context c) {
        NotificationChannel n = new NotificationChannel(CH, "Listening", NotificationManager.IMPORTANCE_LOW);
        n.setShowBadge(false);
        c.getSystemService(NotificationManager.class).createNotificationChannel(n);
    }

    static Notification.Builder builder(Context c) {
        Notification.Builder b = new Notification.Builder(c, CH);
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b;
    }

    static void foreground(Service s, int id, Notification n) {
        if (Build.VERSION.SDK_INT >= 30) s.startForeground(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        else s.startForeground(id, n);
    }

    static void start(Context c, Intent i) { c.startForegroundService(i); }

    /** Two short pulses. A long buzz is loud to the microphone and can hide a repetition. */
    static void vibrate(Context c) {
        c.getSystemService(Vibrator.class).vibrate(VibrationEffect.createWaveform(new long[]{0, 70, 90, 70}, -1));
    }

    /** Writes a recording to the Downloads folder. Returns its name, or null. */
    static String saveWav(Context c, short[] pcm, int len) {
        if (Build.VERSION.SDK_INT < 29) return null;
        String name = "dhikr-recording-" + System.currentTimeMillis() / 1000 + ".wav";
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, "audio/x-wav");
        Uri u = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (u == null) return null;
        try (OutputStream o = c.getContentResolver().openOutputStream(u)) {
            ByteBuffer b = ByteBuffer.allocate(44 + len * 2).order(ByteOrder.LITTLE_ENDIAN);
            b.put("RIFF".getBytes()).putInt(36 + len * 2).put("WAVEfmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1)
                    .putInt(Features.RATE).putInt(Features.RATE * 2).putShort((short) 2).putShort((short) 16).put("data".getBytes()).putInt(len * 2);
            for (int i = 0; i < len; i++) b.putShort(pcm[i]);
            o.write(b.array());
            return name;
        } catch (IOException e) { return null; }
    }
}
