package com.hexvai.videomerger;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * Foreground service that only keeps the process alive while an export runs and owns the
 * progress notification. The actual work is done by {@link ExportManager}.
 */
public class ExportService extends Service {

    private static final String CHANNEL_PROGRESS = "export_progress";
    private static final String CHANNEL_RESULT = "export_result";
    private static final int ID_PROGRESS = 1001;
    private static final int ID_RESULT = 1002;

    // ------------------------------------------------------------------ public helpers

    /** Starts the foreground service. Failure is not fatal: the export still runs in-process. */
    public static void start(Context context) {
        Intent i = new Intent(context, ExportService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(i);
            } else {
                context.startService(i);
            }
        } catch (RuntimeException ignored) {
            // e.g. background-start restrictions; export continues while the app is visible.
        }
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, ExportService.class));
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(ID_PROGRESS);
    }

    public static void updateProgress(Context context, String text, int percent) {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        try {
            nm.notify(ID_PROGRESS, buildProgress(context, text, percent));
        } catch (RuntimeException ignored) {
            // notifications are best-effort
        }
    }

    public static void showResult(Context context, String title, String text) {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        ensureChannels(context);
        Notification.Builder b = newBuilder(context, CHANNEL_RESULT)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(openAppIntent(context))
                .setAutoCancel(true);
        try {
            nm.notify(ID_RESULT, b.build());
        } catch (RuntimeException ignored) {
            // notifications are best-effort
        }
    }

    // ------------------------------------------------------------------ Service

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = buildProgress(this, "Preparing…", -1);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(ID_PROGRESS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(ID_PROGRESS, n);
            }
        } catch (RuntimeException e) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ------------------------------------------------------------------ internals

    private static Notification buildProgress(Context context, String text, int percent) {
        ensureChannels(context);
        Notification.Builder b = newBuilder(context, CHANNEL_PROGRESS)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentTitle("Merging videos")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openAppIntent(context));
        if (percent >= 0) {
            b.setProgress(100, Math.min(100, percent), false);
        } else {
            b.setProgress(0, 0, true);
        }
        return b.build();
    }

    @SuppressWarnings("deprecation")
    private static Notification.Builder newBuilder(Context context, String channel) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(context, channel)
                : new Notification.Builder(context);
    }

    private static PendingIntent openAppIntent(Context context) {
        Intent i = new Intent(context, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(context, 0, i, flags);
    }

    private static void ensureChannels(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL_PROGRESS, "Export progress", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL_RESULT, "Export results", NotificationManager.IMPORTANCE_DEFAULT));
    }
}
