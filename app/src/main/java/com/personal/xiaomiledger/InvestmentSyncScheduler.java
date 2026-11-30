package com.personal.xiaomiledger;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import java.util.Calendar;

/** One inexact local-time alarm, re-armed after delivery and after boot. */
final class InvestmentSyncScheduler {
    static final String ACTION_DAILY_SYNC = "com.personal.xiaomiledger.action.DAILY_INVESTMENT_SYNC";
    private static final int REQUEST_DAILY_SYNC = 50021;

    private InvestmentSyncScheduler() {}

    static synchronized void scheduleNext21(Context context) {
        if (!InvestmentQuoteClient.isAutoSyncEnabled(context)) {
            cancel(context);
            return;
        }
        Context app = context.getApplicationContext();
        AlarmManager alarms = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) return;
        long now = System.currentTimeMillis();
        Calendar next = Calendar.getInstance();
        next.setTimeInMillis(now);
        next.set(Calendar.HOUR_OF_DAY, 21);
        next.set(Calendar.MINUTE, 0);
        next.set(Calendar.SECOND, 0);
        next.set(Calendar.MILLISECOND, 0);
        if (next.getTimeInMillis() <= now) next.add(Calendar.DAY_OF_YEAR, 1);
        PendingIntent pending = pendingIntent(app, PendingIntent.FLAG_UPDATE_CURRENT);
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.getTimeInMillis(), pending);
    }

    static synchronized void cancel(Context context) {
        Context app = context.getApplicationContext();
        PendingIntent pending = pendingIntent(app, PendingIntent.FLAG_NO_CREATE);
        if (pending == null) return;
        AlarmManager alarms = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        if (alarms != null) alarms.cancel(pending);
        pending.cancel();
    }

    private static PendingIntent pendingIntent(Context context, int flags) {
        Intent intent = new Intent(context, InvestmentSyncReceiver.class).setAction(ACTION_DAILY_SYNC);
        return PendingIntent.getBroadcast(context, REQUEST_DAILY_SYNC, intent, flags | PendingIntent.FLAG_IMMUTABLE);
    }
}
