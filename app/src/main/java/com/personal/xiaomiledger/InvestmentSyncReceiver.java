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
        try {
            InvestmentSyncJobService.enqueue(context);
        } catch (RuntimeException e) {
            Log.w("InvestmentSync", "Could not schedule investment sync job", e);
        }
    }
}
