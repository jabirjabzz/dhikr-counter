package com.jabir.dhikr;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;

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

    static void vibrate(Context c, long ms) {
        c.getSystemService(Vibrator.class).vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
    }
}
