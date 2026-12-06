package com.personal.xiaomiledger;

import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

public class PaymentNotificationListener extends NotificationListenerService {
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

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

    @Override
    public void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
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
            // 仅实时钱包通知先写入钱包上下文；银行通知统一在 AutoSaveManager 同步锁内完成上下文融合，消除线程竞态。
            if (!fromActiveScan && RecentPaymentGate.isWalletSource(payment)) {
                payment = PaymentContextStore.enrichBankPayment(this, payment);
                PaymentContextStore.rememberIfUseful(this, pkg,
                        payment.rawText, System.currentTimeMillis(), true);
            }
            if (AutoSaveManager.tryAutoSave(this, store, payment, fromActiveScan)) return;
            // 钱包通知未明确扣款卡（或仅来自支付前预览的零钱）时，短延迟等待银行卡实扣通知，避免微信与银行卡双弹/双扣
            if (!fromActiveScan && AutoSaveManager.shouldDeferWalletPayment(store, payment)) {
                boolean isPrimary = RecentPaymentGate.registerPendingWalletReminder(this, payment);
                if (isPrimary) {
                    final ParsedPayment deferred = payment;
                    mainHandler.postDelayed(() -> AutoSaveManager.finishDeferredWalletPayment(
                            getApplicationContext(), deferred, "金额或账户待补全，已发出提醒"),
                            RecentPaymentGate.WALLET_DEFER_MS);
                }
                return;
            }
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
