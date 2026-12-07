package com.personal.xiaomiledger;

import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import java.util.ArrayList;
import java.util.List;

public class PaymentNotificationListener extends NotificationListenerService {
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        LedgerKeepAliveService.ensureRunning(this);
        StatusBarNotification[] notifications = getActiveNotifications();
        if (notifications == null || notifications.length == 0) return;
        // 扫描状态栏已有通知时按“非零银行/其他 -> 钱包 -> 0金额银行”三轮处理，
        // 确保同时挂在通知栏的“微信支付 已支付¥XX”与“中国银行 借记卡动账提醒”能直接合并为一笔银行账单。
        List<StatusBarNotification> normal = new ArrayList<>();
        List<StatusBarNotification> wallets = new ArrayList<>();
        List<StatusBarNotification> zeroBanks = new ArrayList<>();
        for (StatusBarNotification sbn : notifications) {
            if (sbn == null || getPackageName().equals(sbn.getPackageName())) continue;
            if (PaymentParser.shouldIgnoreNotification(sbn)) continue;
            ParsedPayment preview = PaymentParser.parse(sbn);
            if (preview == null) {
                normal.add(sbn);
            } else if (RecentPaymentGate.isWalletSource(preview)) {
                wallets.add(sbn);
            } else if (PaymentContextStore.isBankSource(preview) && preview.amountCents <= 0) {
                zeroBanks.add(sbn);
            } else {
                normal.add(sbn);
            }
        }
        for (StatusBarNotification sbn : normal) handleNotification(sbn, true);
        for (StatusBarNotification sbn : wallets) handleNotification(sbn, true);
        for (StatusBarNotification sbn : zeroBanks) handleNotification(sbn, true);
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
            // 钱包通知未明确扣款卡（如“微信支付 已支付¥16.00”）时，延迟 5 秒等待银行卡实扣通知；
            // 若 5 秒内无银行通知则默认落入微信零钱（仍支持迟到银行通知自动迁移校正）。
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
            // 银行隐私推送隐藏金额（如中国银行“您有1条消息 借记卡动账提醒”）时，
            // 同样延迟 5 秒等待可能紧随其后的微信/支付宝已支付通知来补全金额，避免弹出“金额待填写”。
            if (!fromActiveScan && AutoSaveManager.shouldDeferZeroAmountBank(store, payment)) {
                String bankAccount = store.inferAccount(payment.rawText, payment.sourceApp);
                boolean isPrimary = RecentPaymentGate.registerPendingZeroAmountBank(this, payment, bankAccount);
                if (isPrimary) {
                    final ParsedPayment deferredBank = payment;
                    mainHandler.postDelayed(() -> AutoSaveManager.finishDeferredZeroAmountBank(
                            getApplicationContext(), deferredBank),
                            RecentPaymentGate.ZERO_AMOUNT_BANK_DEFER_MS);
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
