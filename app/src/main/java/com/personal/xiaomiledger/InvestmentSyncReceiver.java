package com.personal.xiaomiledger;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Keeps network work off the broadcast/main thread; the next alarm is armed first. */
public final class InvestmentSyncReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            InvestmentSyncScheduler.scheduleNext21(context);
            LedgerKeepAliveService.ensureRunning(context);
            return;
        }
        if (!InvestmentSyncScheduler.ACTION_DAILY_SYNC.equals(action)) return;
        InvestmentSyncScheduler.scheduleNext21(context);
        if (!InvestmentQuoteClient.isAutoSyncEnabled(context)) return;
        Context app = context.getApplicationContext();
        PendingResult pending = goAsync();
        try {
            new Thread(() -> {
                try {
                    InvestmentQuoteClient.syncAll(app);
                } catch (RuntimeException e) {
                    Log.w("InvestmentSync", "Scheduled investment sync failed", e);
                } finally {
                    pending.finish();
                }
            }, "investment-quote-sync").start();
        } catch (RuntimeException e) {
            pending.finish();
            Log.w("InvestmentSync", "Could not start investment sync thread", e);
        }
    }
}
