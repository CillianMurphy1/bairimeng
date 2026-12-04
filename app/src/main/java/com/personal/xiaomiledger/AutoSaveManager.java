package com.personal.xiaomiledger;

import android.content.Context;
import android.content.SharedPreferences;
import java.text.SimpleDateFormat;
import java.util.Date;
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
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(AUTO_SAVE, true);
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
            // 明确黄金交易但校验未通过（如超卖/价差过大），绝不降级成普通消费，且仅提醒一次不重复写日志
            if (!RecentPaymentGate.wasReminded(context, payment)) {
                RecentPaymentGate.markReminded(context, payment);
                NotificationHelper.showPending(context, payment);
            }
            return true;
        }

        // 单条通知明确体现钱包提现到银行卡（如“微信零钱提现到招商银行”）
        if (tryHandleSingleNoticeTransfer(context, store, payment, account)) {
            return true;
        }

        // 正向跨账户转账/充值配对：入账晚于转出到达
        boolean walletOrTransit = "长安通互联互通卡".equals(account)
                || "微信零钱".equals(account)
                || "支付宝余额".equals(account);
        if ("income".equals(payment.type)
                && (PaymentContextStore.isBankSource(payment) || walletOrTransit)
                && containsAny(payment.rawText, "转账", "跨行", "增加", "充值", "转入", "提现", "入账", "到账")) {
            Transaction existingTransfer = store.findAndEnrichRecentTransferTo(
                    account, payment.amountCents, payment.occurredAt, payment.rawText);
            if (existingTransfer != null) {
                RecentPaymentGate.shouldSkipAndRemember(context, payment);
                store.logAutoRecord("duplicate", payment.sourceApp, payment.rawText,
                        "已合并同笔内部转账：" + existingTransfer.accountName + " -> " + existingTransfer.targetAccountName,
                        payment.amountCents, existingTransfer.id, account, "");
                return true;
            }
            Transaction transfer = store.completeRecentBankTransferTo(account, payment);
            if (transfer != null) {
                finalizePairedTransfer(context, store, transfer, payment, "跨账户转账自动配对");
                return true;
            }
        }

        // 反向跨账户转账/充值配对：银行扣款晚于转入方通知到达
        if ("expense".equals(payment.type)
                && (PaymentContextStore.isBankSource(payment) || account.endsWith("银行"))) {
            Transaction transfer = store.completeRecentBankTransferFrom(account, payment);
            if (transfer != null) {
                finalizePairedTransfer(context, store, transfer, payment, "跨账户转账反向配对");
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
                // 若补全出了明确商户且原账单仍待确认，检查是否已达高置信直接自动确认
                if (enriched != null && enriched.confirmStatus == Transaction.CONFIRM_PENDING
                        && isAutoSaveEnabled(context)) {
                    ParsedPayment mergedPayment = toParsedPayment(enriched, payment.sourcePackage);
                    String mergedCat = ClassificationRules.inferCategory(
                            enriched.rawText, enriched.sourceApp, enriched.merchant, enriched.type);
                    SmartPurposePredictor.PurposeSuggestion high = SmartPurposePredictor.highConfidenceSuggestion(
                            context, store, mergedPayment, mergedCat);
                    if (high != null && store.confirmTransaction(enriched.id, high.category, high.tag, null, false)) {
                        NotificationHelper.cancelSmartConfirm(context, enriched);
                        PaymentAccessibilityService.dismissSmartConfirm(enriched.id);
                        enriched = store.transactionById(enriched.id);
                        refreshWidgets(context);
                        store.logAutoRecord("saved", payment.sourceApp, payment.rawText,
                                "跨来源补全并自动归类：" + high.category + " / " + high.tag,
                                payment.amountCents, enrichedId, account, "");
                        if (enriched != null) NotificationHelper.showAutoSaved(context, enriched);
                        return true;
                    }
                }
                refreshWidgets(context);
                if (enriched != null && enriched.confirmStatus == Transaction.CONFIRM_PENDING) presentPending(context, store, enriched);
                store.logAutoRecord("saved", payment.sourceApp, payment.rawText, "跨来源补全已有账单",
                        payment.amountCents, enrichedId, account, "");
                return true;
            }
        }

        // 智能退款原单关联
        String refundHint = null;
        if ("refund".equals(tx.type)) {
            Transaction orig = store.findRefundOriginalCandidate(account, tx.amountCents, tx.merchant, tx.occurredAt);
            if (orig != null) {
                tx.refundOriginalId = orig.id;
                if (orig.category != null && !orig.category.isEmpty() && !"其它".equals(orig.category)) {
                    tx.category = orig.category;
                } else {
                    tx.category = "退款";
                }
                tx.confirmTag = "退款";
                tx.tags = "退款";
                String origTitle = (orig.merchant != null && !orig.merchant.isEmpty()) ? orig.merchant : orig.category;
                tx.note = "关联原消费（" + origTitle + " ¥" + PaymentParser.formatMoney(orig.amountCents) + "） · " + tx.note;
                refundHint = "已关联原消费";
            } else {
                tx.category = "退款";
                tx.confirmTag = "退款";
                tx.tags = "退款";
            }
        }

        SmartRuleStore.CustomRule matchedRule = SmartRuleStore.matchRule(
                context, payment.rawText, payment.merchant, payment.sourceApp, payment.type);
        if (matchedRule != null && !"refund".equals(tx.type)) {
            tx.category = matchedRule.category;
        }

        SmartPurposePredictor.PurposeSuggestion highConf = SmartPurposePredictor.highConfidenceSuggestion(
                context, store, payment, tx.category);
        boolean pending = !isAutoSaveEnabled(context) || highConf == null;
        if (!pending) {
            if (!"refund".equals(tx.type)) {
                tx.category = highConf.category;
                tx.confirmTag = highConf.tag;
                tx.tags = highConf.tag;
            }
            tx.confirmStatus = Transaction.CONFIRM_CONFIRMED;
        }
        long id = pending ? store.insertPending(tx) : store.insert(tx);
        if (id <= 0) return store.hasNotificationKey(payment.notificationKey);
        tx.id = id;
        RecentPaymentGate.shouldSkipAndRemember(context, payment);
        RecentPaymentGate.rememberTransactionSource(context, id, payment);
        refreshWidgets(context);

        String extraHint = refundHint;
        if ("expense".equals(tx.type)
                && store.hasRecentSameAmountExpense(id, tx.accountName, tx.amountCents, tx.occurredAt, 300000L)) {
            extraHint = "⚠️5分钟内已有同额支出";
        }
        String reasonLabel = pending
                ? "后台入账，待确认用途："
                : ("高置信自动入账（" + (highConf != null ? highConf.reason : "智能规则") + "）：");
        store.logAutoRecord("saved", payment.sourceApp, payment.rawText,
                reasonLabel + tx.category + " / " + account,
                payment.amountCents, id, account, "");
        if (pending) {
            presentPending(context, store, tx);
        } else {
            NotificationHelper.showAutoSaved(context, tx, extraHint);
        }
        if ("expense".equals(tx.type)) {
            checkBudgetAlerts(context, store, tx);
        }
        return true;
    }

    private static void finalizePairedTransfer(Context context, TransactionStore store,
                                               Transaction transfer, ParsedPayment payment, String logPrefix) {
        if (transfer.confirmStatus == Transaction.CONFIRM_PENDING) {
            store.confirmTransaction(transfer.id, "转账", "转账", null, false);
            transfer.confirmStatus = Transaction.CONFIRM_CONFIRMED;
            NotificationHelper.cancelSmartConfirm(context, transfer);
            PaymentAccessibilityService.dismissSmartConfirm(transfer.id);
        }
        RecentPaymentGate.shouldSkipAndRemember(context, payment);
        RecentPaymentGate.rememberTransactionSource(context, transfer.id, payment);
        refreshWidgets(context);
        store.logAutoRecord("saved", payment.sourceApp, payment.rawText,
                logPrefix + "：" + transfer.accountName + " -> " + transfer.targetAccountName,
                payment.amountCents, transfer.id, transfer.accountName, "");
        NotificationHelper.showAutoSaved(context, transfer, "已自动配对内部转账");
    }

    private static boolean tryHandleSingleNoticeTransfer(Context context, TransactionStore store,
                                                         ParsedPayment payment, String inferredAccount) {
        String raw = payment.rawText == null ? "" : payment.rawText;
        if (containsAny(raw, "失败", "未成功", "撤销", "已取消", "退回", "处理中", "审核中")
                || !containsAny(raw, "提现", "转出到", "转入到", "提现到", "提现至")) {
            return false;
        }
        String fromAccount = null;
        String toAccount = null;
        if (containsAny(raw, "零钱提现", "微信零钱") && containsAny(raw, "提现")) {
            fromAccount = "微信零钱";
            toAccount = extractMentionedBank(raw);
        } else if (containsAny(raw, "支付宝提现", "余额宝提现", "余额提现", "余额宝转出")) {
            fromAccount = "支付宝余额";
            toAccount = extractMentionedBank(raw);
        }
        if (fromAccount == null || toAccount == null || fromAccount.equals(toAccount)) {
            return false;
        }
        // 若另一端已先到达并写入 income，优先反向配对升级，不重复记一笔
        Transaction paired = store.completeRecentBankTransferFrom(fromAccount, payment);
        if (paired != null) {
            finalizePairedTransfer(context, store, paired, payment, "提现转账自动配对");
            return true;
        }
        Transaction existing = store.findAndEnrichRecentTransferTo(toAccount, payment.amountCents, payment.occurredAt, raw);
        if (existing != null) {
            RecentPaymentGate.shouldSkipAndRemember(context, payment);
            return true;
        }
        Transaction tx = new Transaction();
        tx.type = "transfer";
        tx.amountCents = payment.amountCents;
        tx.sourceApp = payment.sourceApp;
        tx.accountName = fromAccount;
        tx.targetAccountName = toAccount;
        tx.category = "转账";
        tx.confirmTag = "提现";
        tx.tags = "提现";
        tx.merchant = toAccount;
        tx.note = raw;
        tx.rawText = raw;
        tx.notificationKey = payment.notificationKey;
        tx.occurredAt = payment.occurredAt > 0 ? payment.occurredAt : System.currentTimeMillis();
        tx.createdAt = System.currentTimeMillis();
        tx.confirmStatus = Transaction.CONFIRM_CONFIRMED;
        long id = store.insert(tx);
        if (id <= 0) return store.hasNotificationKey(payment.notificationKey);
        tx.id = id;
        RecentPaymentGate.shouldSkipAndRemember(context, payment);
        RecentPaymentGate.rememberTransactionSource(context, id, payment);
        refreshWidgets(context);
        store.logAutoRecord("saved", payment.sourceApp, raw,
                "自动识别内部提现：" + fromAccount + " -> " + toAccount,
                payment.amountCents, id, fromAccount, "");
        NotificationHelper.showAutoSaved(context, tx);
        return true;
    }

    private static String extractMentionedBank(String raw) {
        if (raw == null) return null;
        if (containsAny(raw, "中国银行", "中行")) return "中国银行";
        if (containsAny(raw, "交通银行", "交行")) return "交通银行";
        if (containsAny(raw, "招商银行", "招行")) return "招商银行";
        if (containsAny(raw, "浙商银行")) return "浙商银行";
        if (containsAny(raw, "工商银行", "工行")) return "工商银行";
        if (containsAny(raw, "农业银行", "农行")) return "农业银行";
        if (containsAny(raw, "建设银行", "建行")) return "建设银行";
        if (containsAny(raw, "邮储银行", "邮政储蓄")) return "邮储银行";
        if (containsAny(raw, "中信银行")) return "中信银行";
        if (containsAny(raw, "浦发银行")) return "浦发银行";
        if (containsAny(raw, "平安银行")) return "平安银行";
        if (containsAny(raw, "兴业银行")) return "兴业银行";
        if (containsAny(raw, "民生银行")) return "民生银行";
        if (containsAny(raw, "光大银行")) return "光大银行";
        if (containsAny(raw, "广发银行")) return "广发银行";
        return null;
    }

    private static void checkBudgetAlerts(Context context, TransactionStore store, Transaction tx) {
        if (context == null || store == null || tx == null) return;
        long now = System.currentTimeMillis();
        String ym = new SimpleDateFormat("yyyyMM", Locale.CHINA).format(new Date(now));
        checkOneBudget(context, store, ym, "总预算", now);
        if (tx.category != null && !tx.category.trim().isEmpty() && !"总预算".equals(tx.category.trim())) {
            checkOneBudget(context, store, ym, tx.category.trim(), now);
        }
    }

    private static void checkOneBudget(Context context, TransactionStore store, String ym, String scope, long now) {
        TransactionStore.BudgetProgress bp = store.currentMonthBudgetProgress(scope, now);
        if (bp == null || bp.budgetCents <= 0) return;
        if (bp.overBudget) {
            if (SmartRuleStore.markBudgetAlertIfNeeded(context, ym + ":" + scope + ":100")) {
                NotificationHelper.showBudgetAlert(context,
                        "预算超支提醒 · " + scope,
                        "本月已支出 ¥" + PaymentParser.formatMoney(bp.spentCents)
                                + "，超出预算 ¥" + PaymentParser.formatMoney(bp.spentCents - bp.budgetCents));
            }
        } else if (bp.percent >= 80) {
            if (SmartRuleStore.markBudgetAlertIfNeeded(context, ym + ":" + scope + ":80")) {
                NotificationHelper.showBudgetAlert(context,
                        "预算预警 · " + scope + "已用 " + bp.percent + "%",
                        "剩余 ¥" + PaymentParser.formatMoney(Math.max(0, bp.remainingCents))
                                + "，本月余 " + bp.daysLeft + " 天（日均可花 ¥"
                                + PaymentParser.formatMoney(bp.dailyAllowanceCents) + "）");
            }
        }
    }

    private static ParsedPayment toParsedPayment(Transaction tx, String sourcePackage) {
        ParsedPayment p = new ParsedPayment();
        p.type = tx.type;
        p.amountCents = tx.amountCents;
        p.sourcePackage = sourcePackage == null ? "" : sourcePackage;
        p.sourceApp = tx.sourceApp;
        p.merchant = tx.merchant;
        p.rawText = tx.rawText;
        p.notificationKey = tx.notificationKey;
        p.occurredAt = tx.occurredAt;
        return p;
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
            if (!RecentPaymentGate.wasReminded(context, payment)) {
                store.logAutoRecord("recognized", distinctSource, raw,
                        "黄金交易待确认：" + res.errorMessage, payment.amountCents, 0L, bankAccount, dedupeKey);
            }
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

    static double extractExplicitGoldGrams(String raw) {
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
