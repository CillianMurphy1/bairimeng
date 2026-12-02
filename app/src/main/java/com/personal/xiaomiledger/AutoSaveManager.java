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
    private static final Pattern ORDER_ID_PATTERN = Pattern.compile("(?:订单号|流水号|交易单号|交易号|单号|编号)[:：\\s#]*([A-Za-z0-9_-]{8,40})");
    private static final int GOLD_NOT_APPLICABLE = 0;
    private static final int GOLD_HANDLED = 1;
    private static final int GOLD_NEEDS_CONFIRM = 2;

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

        int goldStatus = tryHandleGoldTradeNotification(context, store, payment, account);
        if (goldStatus == GOLD_HANDLED) {
            return true;
        }
        if (goldStatus == GOLD_NEEDS_CONFIRM) {
            // 明确黄金交易但校验未通过（如超卖/价差过大），绝不降级成普通消费，交由通知提醒人工确认
            return false;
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
                store.logAutoRecord("saved", payment.sourceApp, payment.rawText, "跨来源补全已有账单",
                        payment.amountCents, enrichedId, account, "");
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
                (pending ? "后台入账，待确认用途：" : "高置信自动入账：") + tx.category + " / " + account,
                payment.amountCents, id, account, "");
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

    private static int tryHandleGoldTradeNotification(Context context, TransactionStore store,
                                                      ParsedPayment payment, String account) {
        String raw = payment.rawText == null ? "" : payment.rawText;
        if (containsAny(raw, "测试提醒", "黄金雷达", "雷达", "Webhook",
                "失败", "未成功", "撤单", "已撤销", "已取消", "待确认", "处理中", "审核中", "受理中", "预约")) {
            return GOLD_NOT_APPLICABLE;
        }

        boolean explicitGold = containsAny(raw, "积存金", "卖金", "买金", "购金", "浙商黄金")
                || (containsAny(raw, "黄金") && containsAny(payment.sourceApp, "京东", "浙商"));
        boolean zheshangDefaultGold = !explicitGold
                && "浙商银行".equals(account)
                && ("expense".equals(payment.type) || "income".equals(payment.type))
                && payment.amountCents >= 30000L
                && !isNonGoldBankMovement(raw);
        if (!explicitGold && !zheshangDefaultGold) return GOLD_NOT_APPLICABLE;

        boolean isSell;
        boolean isBuy;
        if (explicitGold) {
            isSell = containsAny(raw, "卖金", "赎回", "卖出")
                    || ("income".equals(payment.type) && containsAny(raw, "积存金", "黄金"));
            isBuy = !isSell && (containsAny(raw, "买金", "购金", "买入", "申购")
                    || ("expense".equals(payment.type) && containsAny(raw, "积存金", "黄金")));
        } else {
            isBuy = "expense".equals(payment.type);
            isSell = "income".equals(payment.type);
        }
        if (!isSell && !isBuy) return GOLD_NOT_APPLICABLE;

        double explicitGrams = extractExplicitGoldGrams(raw);
        String bankAccount = (containsAny(raw, "浙商") || "浙商银行".equals(account)) ? "浙商银行" : account;
        long occurredAt = payment.occurredAt > 0 ? payment.occurredAt : System.currentTimeMillis();
        String direction = isBuy ? "buy" : "sell";
        String distinctSource = resolveDistinctGoldSource(payment);
        String orderId = extractOrderId(raw);
        String dedupeKey = orderId.length() > 0
                ? ("order:" + direction + ":" + orderId)
                : ("gold:" + direction + ":" + payment.amountCents + ":" + occurredAt + ":" + Math.abs(raw.hashCode()));

        TransactionStore.GoldTradeResult res = store.applyGoldTradeTransaction(
                bankAccount, isBuy, payment.amountCents, explicitGrams,
                distinctSource, raw, payment.notificationKey, occurredAt, dedupeKey);
        if (!res.success) {
            if (zheshangDefaultGold) return GOLD_NOT_APPLICABLE;
            store.logAutoRecord("recognized", distinctSource, raw,
                    "黄金交易待确认：" + res.errorMessage, payment.amountCents, 0L, bankAccount, dedupeKey);
            return GOLD_NEEDS_CONFIRM;
        }

        RecentPaymentGate.shouldSkipAndRemember(context, payment);
        if (res.transactionId > 0) {
            RecentPaymentGate.rememberTransactionSource(context, res.transactionId, payment);
        }
        refreshWidgets(context);

        String gramLabel = TransactionStore.formatGrams(res.grams);
        if (res.duplicate) {
            store.logAutoRecord("duplicate", distinctSource, raw,
                    "已合并同笔黄金交易（" + (isSell ? "卖金 " : "买金 ") + gramLabel + "），未重复扣款/改克重",
                    payment.amountCents, res.transactionId, bankAccount, dedupeKey);
            return GOLD_HANDLED;
        }

        Transaction tx = store.transactionById(res.transactionId);
        store.logAutoRecord("saved", distinctSource, raw,
                (isSell ? "自动卖金 " : "自动买金 ") + gramLabel + "："
                        + (isSell ? "黄金交易池 → " + bankAccount : bankAccount + " → 黄金交易池"),
                payment.amountCents, res.transactionId, bankAccount, dedupeKey);
        if (tx != null) {
            NotificationHelper.showAutoSaved(context, tx);
        }
        return GOLD_HANDLED;
    }

    private static String resolveDistinctGoldSource(ParsedPayment payment) {
        if ("com.jd.jrapp".equals(payment.sourcePackage)) return "京东金融";
        if ("com.czbank.mbank".equals(payment.sourcePackage)) return "浙商银行";
        if (payment.sourcePackage != null && payment.sourcePackage.contains("mms")) return "银行短信";
        return payment.sourceApp == null || payment.sourceApp.length() == 0 ? "浙商银行" : payment.sourceApp;
    }

    private static String extractOrderId(String raw) {
        if (raw == null || raw.length() == 0) return "";
        Matcher m = ORDER_ID_PATTERN.matcher(raw);
        return m.find() ? m.group(1) : "";
    }

    private static boolean isNonGoldBankMovement(String raw) {
        return containsAny(raw, "微信", "财付通", "支付宝", "淘宝", "天猫", "美团", "饿了么",
                "超市", "餐饮", "工资", "社保", "公积金", "话费", "电费", "水费", "燃气",
                "地铁", "公交", "跨行转账", "他行", "转入招行", "转入中行", "转入交行", "信用卡还款", "基金");
    }

    private static double extractExplicitGoldGrams(String raw) {
        if (raw == null) return 0;
        Matcher m = GOLD_GRAMS_PATTERN.matcher(raw);
        if (m.find()) {
            try {
                double parsed = Double.parseDouble(m.group(1));
                if (parsed > 0 && parsed <= 1000) return parsed;
            } catch (NumberFormatException ignored) {}
        }
        return 0;
    }

    private static boolean containsAny(String raw, String... words) {
        if (raw == null) return false;
        for (String word : words) if (raw.contains(word)) return true;
        return false;
    }
}
