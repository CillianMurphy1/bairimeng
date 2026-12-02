package com.personal.xiaomiledger;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * 静默低打扰前台保活服务：
 * 防止小米 HyperOS 后台冻结杀死 PaymentNotificationListener，导致夜间/锁屏期间漏收买金、卖金与银行动账通知。
 */
public final class LedgerKeepAliveService extends Service {
    private static final String PREFS = "automation_settings";
    private static final String KEY_ENABLED = "keep_alive_foreground";
    private static final String CHANNEL_ID = "ledger_keepalive_v1";
    private static final int NOTIFICATION_ID = 41001;

    static boolean isEnabled(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return prefs.getBoolean(KEY_ENABLED, true);
    }

    static void setEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ENABLED, enabled)
                .apply();
        if (enabled) {
            ensureRunning(context);
        } else {
            stopServiceSafe(context);
        }
    }

    static void ensureRunning(Context context) {
        if (context == null || !isEnabled(context)) return;
        Context app = context.getApplicationContext();
        Intent intent = new Intent(app, LedgerKeepAliveService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                app.startForegroundService(intent);
            } else {
                app.startService(intent);
            }
        } catch (RuntimeException ignored) {
            // Android 12+ background FGS restriction fallback; will start cleanly on next foreground/listener event.
        }
    }

    static void stopServiceSafe(Context context) {
        if (context == null) return;
        try {
            context.getApplicationContext().stopService(new Intent(context.getApplicationContext(), LedgerKeepAliveService.class));
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        promoteToForeground();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!isEnabled(this)) {
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        promoteToForeground();
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void promoteToForeground() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null && Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "自动记账后台守护", NotificationManager.IMPORTANCE_MIN);
            channel.setDescription("静默保持银行、微信与黄金交易通知监听在线，防止系统后台冻结漏记");
            channel.setShowBadge(false);
            channel.setSound(null, null);
            channel.enableVibration(false);
            manager.createNotificationChannel(channel);
        }
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 41001, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        Notification notification = builder
                .setSmallIcon(android.R.drawable.ic_menu_agenda)
                .setContentTitle("白日夢自动记账守护中")
                .setContentText("实时监听银行、支付与黄金买卖通知")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pi)
                .build();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (RuntimeException ignored) {
            stopSelf();
        }
    }
}
