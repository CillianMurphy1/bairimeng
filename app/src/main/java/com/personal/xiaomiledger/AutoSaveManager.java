package com.personal.xiaomiledger;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class AutoSaveManager {
    private static final String PREFS = "automation_settings";
    private static final String AUTO_SAVE = "auto_save_high_confidence";
    private static final Pattern GOLD_GRAMS_PATTERN = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)\\s*(?:克|g|G)");

    private AutoSaveManager() {}

    static boolean isAutoSaveEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(AUTO_SAVE, false);
    }

    static void setAutoSaveEnabled(Context context, boolean enabled) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit().putBoolean(AUTO_SAVE, enabled).apply();
    }

    /** Serialize both capture sources through insertion and fusion, before any presentation. */
    static synchronized boolean tryAutoSave(Context context, TransactionStore store, ParsedPayment payment) {
        if (payment == null) return false;
        if (store.hasNotificationKey(payment.notificationKey) || RecentPaymentGate.wasHandled(context, payment)) {
            enrichExistingDelivery(context, store, payment);
            return true;
        }
        payment = PaymentContextStore.enrichBankPayment(context, payment);
        if (payment.amountCents <= 0) return false;
        String category = ClassificationRules.inferCategory(payment.rawText, payment.sourceApp, payment.merchant, payment.type);
        String account = store.inferAccount(payment.rawText, payment.sourceApp);
        if (account == null || account.isEmpty() || "未确认账户".equals(account)) return false;

        if (tryHandleGoldTradeNotification(context, store, payment, account)) {
            return true;
        }

        if (PaymentContextStore.isBankSource(payment) && "income".equals(payment.type)
                && containsAny(payment.rawText, "转账", "跨行", "增加")) {
            Transaction transfer = store.completeRecentBankTransferTo(account, payment);
            if (transfer != null) {
                if (transfer.confirmStatus == Transaction.CONFIRM_PENDING) {
                    store.confirmTransaction(transfer.id, "转账", "转账", null, false);
                    transfer.confirmStatus = Transaction.CONFIRM_CONFIRMED;
                }
                RecentPaymentGate.shouldSkipAndRemember(context, payment);
                refreshWidgets(context);
                NotificationHelper.showAutoSaved(context, transfer);
                return true;
            }
        }

        Transaction tx = new Transaction();
        tx.type = payment.type;
        tx.amountCents = payment.amountCents;
        tx.sourceApp = payment.sourceApp;
        tx.accountName = account;
        tx.category = category;
        tx.merchant = payment.merchant == null ? "" : payment.merchant;
        tx.note = payment.rawText;
        tx.rawText = payment.rawText;
        tx.notificationKey = payment.notificationKey;
        tx.occurredAt = payment.occurredAt > 0 ? payment.occurredAt : System.currentTimeMillis();
        tx.createdAt = System.currentTimeMillis();

        Transaction prior = RecentPaymentGate.findFusionCandidate(context, store, tx, payment);
        if (prior != null) {
            long observedAt = tx.occurredAt;
            // Pin the store's amount/account search to the row already checked against source evidence.
            tx.occurredAt = prior.occurredAt;
            long enrichedId = store.enrichRecentTransaction(tx, 1L);
            tx.occurredAt = observedAt;
            if (enrichedId > 0) {
                RecentPaymentGate.rememberTransactionSource(context, enrichedId, payment);
                RecentPaymentGate.shouldSkipAndRemember(context, payment);
                Transaction enriched = store.transactionById(enrichedId);
                refreshWidgets(context);
                if (enriched != null && enriched.confirmStatus == Transaction.CONFIRM_PENDING) presentPending(context, store, enriched);
                store.logAutoRecord("saved", payment.sourceApp, payment.rawText, "跨来源补全已有账单", payment.amountCents);
                return true;
            }
        } else {
            // Short ±8s idempotency fallback for same account/type/amount notification updates.
            long quickMergedId = store.enrichRecentTransaction(tx, 8_000L);
            if (quickMergedId > 0) {
                RecentPaymentGate.rememberTransactionSource(context, quickMergedId, payment);
                RecentPaymentGate.shouldSkipAndRemember(context, payment);
                refreshWidgets(context);
                store.logAutoRecord("saved", payment.sourceApp, payment.rawText, "短时同额通知合并防重", payment.amountCents);
                return true;
            }
        }

        boolean pending = SmartPurposePredictor.needsUserConfirmation(store, payment, category);
        if (!pending) {
            SmartPurposePredictor.PurposeSuggestion learned = SmartPurposePredictor.learnedSuggestion(store, payment);
            if (learned != null) {
                tx.category = learned.category;
                tx.confirmTag = learned.tag;
                tx.tags = learned.tag;
            } else if ("交通".equals(category)) {
                tx.confirmTag = "交通";
                tx.tags = "交通";
            }
            tx.confirmStatus = Transaction.CONFIRM_CONFIRMED;
        }
        long id = pending ? store.insertPending(tx) : store.insert(tx);
        if (id <= 0) return store.hasNotificationKey(payment.notificationKey);
        tx.id = id;
        RecentPaymentGate.shouldSkipAndRemember(context, payment);
        RecentPaymentGate.rememberTransactionSource(context, id, payment);
        refreshWidgets(context);
        store.logAutoRecord("saved", payment.sourceApp, payment.rawText,
                (pending ? "后台入账，待确认用途：" : "高置信自动入账：") + tx.category + " / " + account, payment.amountCents);
        if (pending) presentPending(context, store, tx);
        else NotificationHelper.showAutoSaved(context, tx);
        return true;
    }

    private static void enrichExistingDelivery(Context context, TransactionStore store, ParsedPayment payment) {
        if (!SmartPurposePredictor.hasExplicitMerchant(payment.merchant, payment.sourceApp)) return;
        long knownId = RecentPaymentGate.handledTransactionId(context, payment);
        Transaction existing = knownId > 0 ? store.transactionById(knownId) : null;
        if (existing == null) for (Transaction recent : store.recent(120)) {
            if (payment.notificationKey != null && payment.notificationKey.equals(recent.notificationKey)) {
                existing = recent;
                break;
            }
        }
        if (existing == null || existing.confirmStatus == Transaction.CONFIRM_IGNORED
                || existing.amountCents != payment.amountCents
                || SmartPurposePredictor.hasExplicitMerchant(existing.merchant, existing.sourceApp)) return;
        for (Transaction other : store.recent(120)) {
            if (other.id != existing.id && other.amountCents == existing.amountCents
                    && existing.type.equals(other.type) && existing.accountName.equals(other.accountName)
                    && Math.abs(other.occurredAt - existing.occurredAt) <= 1L) return;
        }
        Transaction detail = new Transaction();
        detail.type = existing.type;
        detail.accountName = existing.accountName;
        detail.amountCents = existing.amountCents;
        detail.occurredAt = existing.occurredAt;
        detail.merchant = payment.merchant;
        detail.rawText = payment.rawText;
        detail.note = payment.rawText;
        long id = store.enrichRecentTransaction(detail, 1L);
        if (id != existing.id) return;
        refreshWidgets(context);
        Transaction enriched = store.transactionById(id);
        if (enriched != null && enriched.confirmStatus == Transaction.CONFIRM_PENDING) presentPending(context, store, enriched);
    }

    private static void presentPending(Context context, TransactionStore store, Transaction tx) {
        NotificationHelper.showSmartConfirm(context, store, tx);
        PaymentAccessibilityService.tryShowSmartConfirm(tx.id);
    }

    static void refreshWidgets(Context context) {
        try {
            LedgerWidgetProvider.updateAllWidgets(context);
        } catch (RuntimeException ignored) {
            // Widget host failure must never undo a committed bill.
        }
    }

    private static boolean tryHandleGoldTradeNotification(Context context, TransactionStore store,
                                                          ParsedPayment payment, String account) {
        String raw = payment.rawText == null ? "" : payment.rawText;
        if (containsAny(raw, "测试提醒", "雷达", "Webhook")) return false;
        boolean mentionsGold = containsAny(raw, "积存金", "卖金", "买金", "购金", "浙商黄金")
                || (containsAny(raw, "黄金") && containsAny(payment.sourceApp, "京东", "浙商"));
        if (!mentionsGold) return false;

        boolean isSell = containsAny(raw, "卖金", "赎回", "卖出")
                || ("income".equals(payment.type) && containsAny(raw, "积存金", "黄金"));
        boolean isBuy = !isSell && (containsAny(raw, "买金", "购金", "买入", "申购")
                || ("expense".equals(payment.type) && containsAny(raw, "积存金", "黄金")));
        if (!isSell && !isBuy) return false;

        List<InvestmentHolding> golds = store.investmentsByType("gold");
        if (golds.isEmpty()) return false;
        InvestmentHolding gold = golds.get(0);

        double amountYuan = payment.amountCents / 100.0;
        double refPrice = gold.lastPrice > 0 ? gold.lastPrice : (gold.avgCost > 0 ? gold.avgCost : 780.0);
        double grams = extractGoldGrams(raw, amountYuan, refPrice);
        if (grams <= 0) return false;

        String bankAccount = containsAny(raw, "浙商") ? "浙商银行" : account;
        Transaction tx = new Transaction();
        tx.type = "transfer";
        tx.amountCents = payment.amountCents;
        tx.sourceApp = payment.sourceApp;
        tx.accountName = isSell ? "黄金交易池" : bankAccount;
        tx.targetAccountName = isSell ? bankAccount : "黄金交易池";
        tx.category = isSell ? "卖金" : "买金";
        String gramLabel = (grams == Math.rint(grams))
                ? String.format(Locale.CHINA, "%.0fg", grams)
                : String.format(Locale.CHINA, "%.2fg", grams);
        tx.confirmTag = (isSell ? "卖金 " : "买金 ") + gramLabel;
        tx.tags = tx.confirmTag;
        tx.merchant = gold.name;
        tx.note = raw;
        tx.rawText = raw;
        tx.notificationKey = payment.notificationKey;
        tx.occurredAt = payment.occurredAt > 0 ? payment.occurredAt : System.currentTimeMillis();
        tx.createdAt = System.currentTimeMillis();
        tx.confirmStatus = Transaction.CONFIRM_CONFIRMED;

        long id = store.insert(tx);
        if (id <= 0) return store.hasNotificationKey(payment.notificationKey);
        tx.id = id;

        // 银行余额已由 transfer 事务更新，此处仅同步扣减/增加交易池克重并按「克重 × 当前单价」重算交易池市值
        store.recordGoldTrade(gold.id, isBuy, grams, amountYuan / grams, false, -1.0);
        RecentPaymentGate.shouldSkipAndRemember(context, payment);
        RecentPaymentGate.rememberTransactionSource(context, id, payment);
        refreshWidgets(context);
        store.logAutoRecord("saved", payment.sourceApp, raw,
                (isSell ? "自动卖金 " : "自动买金 ") + gramLabel + "：" + tx.accountName + " → " + tx.targetAccountName,
                payment.amountCents);
        NotificationHelper.showAutoSaved(context, tx);
        return true;
    }

    private static double extractGoldGrams(String raw, double amountYuan, double refPrice) {
        if (raw != null) {
            Matcher m = GOLD_GRAMS_PATTERN.matcher(raw);
            if (m.find()) {
                try {
                    double parsed = Double.parseDouble(m.group(1));
                    if (parsed > 0 && parsed <= 1000) return parsed;
                } catch (NumberFormatException ignored) {}
            }
        }
        if (refPrice <= 0) return 0;
        // 用户按整克买卖：例如 786.63 / 779.18 ≈ 1.01 -> 1g
        return Math.max(1, Math.round(amountYuan / refPrice));
    }

    private static boolean containsAny(String raw, String... words) {
        if (raw == null) return false;
        for (String word : words) if (raw.contains(word)) return true;
        return false;
    }
}
