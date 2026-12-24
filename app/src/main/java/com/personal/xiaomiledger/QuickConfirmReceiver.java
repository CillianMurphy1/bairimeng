package com.personal.xiaomiledger;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Explicit immutable PendingIntents only; also shared by the accessibility chips. */
public final class QuickConfirmReceiver extends BroadcastReceiver {
    static final String ACTION_CONFIRM = "com.personal.xiaomiledger.CONFIRM_PURPOSE";
    static final String EXTRA_CATEGORY = "category";
    static final String EXTRA_TAG = "purpose_tag";
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();

    static Intent intentForSuggestion(Context context, long id, String category, String tag) {
        return new Intent(context, QuickConfirmReceiver.class)
                .setAction(ACTION_CONFIRM)
                .setData(new Uri.Builder().scheme("ledger").authority("confirm")
                        .appendPath(String.valueOf(id)).appendPath(category).appendPath(tag).build())
                .putExtra(QuickConfirmActivity.EXTRA_TRANSACTION_ID, id)
                .putExtra(EXTRA_CATEGORY, category)
                .putExtra(EXTRA_TAG, tag);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_CONFIRM.equals(intent.getAction())) return;
        long id = intent.getLongExtra(QuickConfirmActivity.EXTRA_TRANSACTION_ID, -1L);
        String category = intent.getStringExtra(EXTRA_CATEGORY);
        String tag = intent.getStringExtra(EXTRA_TAG);
        if (id <= 0 || category == null || category.isEmpty() || tag == null || tag.isEmpty()) return;
        PendingResult result = goAsync();
        Context app = context.getApplicationContext();
        WORKER.execute(() -> {
            try {
                boolean confirmed = confirm(app, id, category, tag);
                new Handler(Looper.getMainLooper()).post(() ->
                        Toast.makeText(app, confirmed ? "已确认 · " + tag : "账单状态已变化，请刷新",
                                Toast.LENGTH_SHORT).show());
            } finally {
                result.finish();
            }
        });
    }

    static synchronized boolean confirm(Context context, long id, String category, String tag) {
        try (TransactionStore store = new TransactionStore(context)) {
            Transaction tx = store.transactionById(id);
            if (tx == null) return false;
            if (tx.confirmStatus != Transaction.CONFIRM_PENDING) {
                NotificationHelper.cancelSmartConfirm(context, tx);
                PaymentAccessibilityService.dismissSmartConfirm(id);
                return false;
            }
            if (!store.confirmPurpose(tx, new Purpose(category, tag), null, false)) return false;
            NotificationHelper.cancelSmartConfirm(context, tx);
            if ("expense".equals(tx.type)) {
                Transaction updated = store.transactionById(id);
                if (updated != null) {
                    AutoSaveManager.checkBudgetAlerts(context, store, updated);
                }
            }
            AutoSaveManager.refreshWidgets(context);
            PaymentAccessibilityService.dismissSmartConfirm(id);
            return true;
        } catch (RuntimeException ignored) {
            return false; // Keep the pending notification available for retry after a database failure.
        }
    }
}
