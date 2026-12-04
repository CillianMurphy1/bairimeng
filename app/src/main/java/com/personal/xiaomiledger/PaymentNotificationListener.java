package com.personal.xiaomiledger;

import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

public class PaymentNotificationListener extends NotificationListenerService {
    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        LedgerKeepAliveService.ensureRunning(this);
        StatusBarNotification[] notifications = getActiveNotifications();
        if (notifications != null) for (StatusBarNotification sbn : notifications) handleNotification(sbn, true);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        handleNotification(sbn, false);
    }

    private void handleNotification(StatusBarNotification sbn, boolean fromActiveScan) {
        if (sbn == null || getPackageName().equals(sbn.getPackageName())) return;
        if (PaymentParser.shouldIgnoreNotification(sbn)) return;
        String pkg = sbn.getPackageName();
        String raw = PaymentParser.rawText(sbn);
        if (raw.isEmpty() || !PaymentParser.isWatchedOrBankLike(pkg, raw)) return;
        String sourceLabel = PaymentParser.sourceNameForPackage(pkg);
        if (SmartRuleStore.isBlockedSource(this, pkg, sourceLabel)) return;
        try (TransactionStore store = new TransactionStore(this)) {
            ParsedPayment payment = PaymentParser.parse(sbn);
            if (payment == null) {
                if (PaymentParser.looksPaymentRelated(raw)) {
                    store.logAutoRecord("ignored", sourceLabel, raw,
                            "解析失败：没有明确金额或动账信息", 0);
                }
                return;
            }
            if (SmartRuleStore.isBlockedSource(this, pkg, payment.sourceApp)) return;
            // Preserve postTime (wall clock) for replayed notifications; never match them to a new context.
            payment = PaymentContextStore.enrichBankPayment(this, payment);
            if (!fromActiveScan) PaymentContextStore.rememberIfUseful(this, pkg,
                    payment.rawText, System.currentTimeMillis());
            if (AutoSaveManager.tryAutoSave(this, store, payment)) return;
            if (RecentPaymentGate.wasReminded(this, payment)) return;
            RecentPaymentGate.markReminded(this, payment);
            String inferredAccount = store.inferAccount(payment.rawText, payment.sourceApp);
            store.logAutoRecord("recognized", payment.sourceApp, payment.rawText,
                    "金额或账户待补全，已发出提醒", payment.amountCents, 0L,
                    "未确认账户".equals(inferredAccount) ? "" : inferredAccount,
                    payment.notificationKey == null ? "" : payment.notificationKey);
            NotificationHelper.showPending(this, payment);
        } catch (RuntimeException ignored) {
            // Do not mark a failed delivery as handled; an active-notification scan can retry it.
        }
    }
}
