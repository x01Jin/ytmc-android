package com.ytmc.converter;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;

/**
 * Foreground service that keeps conversion jobs alive while the app
 * is backgrounded (TECNO/HiOS aggressively kills background work).
 * ConversionService owns the pipeline; this service only carries the
 * ongoing notification and is started/stopped around active jobs.
 */
public class ConversionForegroundService extends Service {

    public static final String CHANNEL_ID = "conversions";
    public static final int NOTIFICATION_ID = 4301;

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannel(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String title = intent == null ? null : intent.getStringExtra("title");
        String text = intent == null ? null : intent.getStringExtra("text");
        int progress = intent == null ? -1 : intent.getIntExtra("progress", -1);
        Notification notification = buildNotification(this,
                title == null ? "Converting" : title,
                text == null ? "Preparing conversion…" : text,
                progress);
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING);
        } else if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    public static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT < 26) {
            return;
        }
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null || manager.getNotificationChannel(CHANNEL_ID) != null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Conversions", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Progress for downloads and conversions running in the background");
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
    }

    public static Notification buildNotification(Context context, String title,
                                                 String text, int progress) {
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(text)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setSilent(true);
        if (progress >= 0) {
            builder.setProgress(100, progress, false);
        } else {
            builder.setProgress(0, 0, true);
        }
        return builder.build();
    }

    public static void notifyProgress(Context context, String title, String text, int progress) {
        ensureChannel(context);
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.notify(NOTIFICATION_ID, buildNotification(context, title, text, progress));
        }
    }

    public static void start(Context context, String title, String text, int progress) {
        ensureChannel(context);
        Intent intent = new Intent(context, ConversionForegroundService.class);
        intent.putExtra("title", title);
        intent.putExtra("text", text);
        intent.putExtra("progress", progress);
        if (Build.VERSION.SDK_INT >= 26) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, ConversionForegroundService.class));
    }
}
