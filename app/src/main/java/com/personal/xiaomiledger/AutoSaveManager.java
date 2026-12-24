package com.personal.xiaomiledger;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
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
    private static volatile Handler deferredHandler;

    private AutoSaveManager() {}

    private static Handler deferredHandler() {
        Handler h = deferredHandler;
        if (h == null) {
            synchronized (AutoSaveManager.class) {
                h = deferredHandler;
                if (h == null) {
                    h = new Handler(Looper.getMainLooper());
                    deferredHandler = h;
                }
            }
        }
        return h;
    }

    static void scheduleDeferredWalletPayment(Context context, ParsedPayment payment, String recognizedLogMsg) {
        if (context == null || payment == null) return;
        final Context app = context.getApplicationContext();
        final ParsedPayment deferred = payment;
        final String logMsg = recognizedLogMsg;
        deferredHandler().postDelayed(
                () -> finishDeferredWalletPayment(app, deferred, logMsg),
                RecentPaymentGate.WALLET_DEFER_MS);
    }

    static void scheduleDeferredZeroAmountBank(Context context, ParsedPayment payment) {
        if (context == null || payment == null) return;
        final Context app = context.getApplicationContext();
        final ParsedPayment deferred = payment;
        deferredHandler().postDelayed(
                () -> finishDeferredZeroAmountBank(app, deferred),
                RecentPaymentGate.ZERO_AMOUNT_BANK_DEFER_MS);
    }

    static boolean isAutoSaveEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(AUTO_SAVE, true);
    }

    static void setAutoSaveEnabled(Context context, boolean enabled) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit().putBoolean(AUTO_SAVE, enabled).apply();
    }

    /** Serialize both capture sources through insertion and fusion, before any presentation. */
    static synchronized boolean tryAutoSave(Context context, TransactionStore store, ParsedPayment payment) {
        return tryAutoSave(context, store, payment, false);
    }

    /**
     * 核心自动记账入口（全局串行）：
     * @param allowPreviewWallet 为 false 时（实时首次到达），仅来自支付前预览页的“微信零钱/支付宝余额”暂不立刻落库，
     *                           留出短暂宽限期等待银行卡实扣通知；宽限期结束后以 true 重试，若仍无银行扣款则正常落入钱包余额。
     */
    static synchronized boolean tryAutoSave(Context context, TransactionStore store,
                                            ParsedPayment payment, boolean allowPreviewWallet) {
        if (payment == null) return false;
        if (store.hasNotificationKey(payment.notificationKey) || RecentPaymentGate.wasHandled(context, payment)) {
            enrichExistingDelivery(context, store, payment);
            return true;
        }
        payment = PaymentContextStore.enrichBankPayment(context, payment);
        String inferred = store.inferAccount(payment.rawText, payment.sourceApp);
        // 银行隐藏金额推送（如中行“您有1条消息 借记卡动账提醒”，amountCents==0）迟到时，
        // 1) 若最近 60 秒内已有涉及该银行的内部转账（如中国银行 -> 支付宝余额），静默融合，避免弹出“金额待填写”；
        // 2) 若最近 60 秒内已有未写明扣款卡的余额宝/零钱转入，原子升级为「银行卡 -> 钱包」内部转账；
        // 3) 若最近 60 秒内已有未绑定银行的试探零钱消费账单，自动补全金额并原子迁移至真实银行卡！
        if (payment.amountCents <= 0) {
            if (PaymentContextStore.isBankSource(payment)
                    && inferred != null && !inferred.isEmpty() && !"未确认账户".equals(inferred)) {
                Transaction recentTransfer = RecentPaymentGate.findRecentTransferForZeroAmountBank(
                        context, store, payment, inferred);
                if (recentTransfer != null) {
                    RecentPaymentGate.shouldSkipAndRemember(context, payment);
                    RecentPaymentGate.rememberTransactionSource(context, recentTransfer.id, payment, inferred);
                    store.logAutoRecord("duplicate", payment.sourceApp, payment.rawText,
                            "已融合同笔银行内部转账动账提醒：" + recentTransfer.accountName + " -> " + recentTransfer.targetAccountName,
                            recentTransfer.amountCents, recentTransfer.id, inferred, "");
                    return true;
                }
                Transaction recentCardTx = RecentPaymentGate.findRecentBankCardTxForZeroAmountBank(
                        context, store, payment, inferred);
                if (recentCardTx != null) {
                    RecentPaymentGate.shouldSkipAndRemember(context, payment);
                    RecentPaymentGate.rememberTransactionSource(context, recentCardTx.id, payment, inferred);
                    store.logAutoRecord("duplicate", payment.sourceApp, payment.rawText,
                            "已融合同笔银行卡动账提醒（" + recentCardTx.sourceApp + " · " + inferred + "）",
                            recentCardTx.amountCents, recentCardTx.id, inferred, "");
                    return true;
                }
                Transaction topUp = RecentPaymentGate.findRecentWalletTopUpForZeroAmountBank(
                        context, store, payment, inferred);
                Transaction withdraw = RecentPaymentGate.findRecentWalletWithdrawForZeroAmountBank(
                        context, store, payment, inferred);
                // 若无方向 0 金额银行提醒同时匹配到近期余额宝转入与转出，存在跨方向歧义，绝不盲配，交由用户确认
                if (topUp != null && withdraw == null) {
                    Transaction upgraded = store.upgradeIncomeToTransferFromBank(topUp.id, inferred, payment.rawText);
                    if (upgraded != null) {
                        NotificationHelper.cancelSmartConfirm(context, topUp);
                        PaymentAccessibilityService.dismissSmartConfirm(topUp.id);
                        finalizePairedTransfer(context, store, upgraded, payment, "余额宝转入自动补全扣款银行");
                        return true;
                    }
                } else if (withdraw != null && topUp == null) {
                    Transaction upgraded = store.upgradeExpenseToTransferToBank(withdraw.id, inferred, payment.rawText);
                    if (upgraded != null) {
                        NotificationHelper.cancelSmartConfirm(context, withdraw);
                        PaymentAccessibilityService.dismissSmartConfirm(withdraw.id);
                        finalizePairedTransfer(context, store, upgraded, payment, "余额宝转出自动补全收款银行");
                        return true;
                    }
                } else if (topUp != null) {
                    return false;
                }
                Transaction tentative = RecentPaymentGate.findTentativeWalletForZeroAmountBank(
                        context, store, payment, inferred);
                if (tentative != null) {
                    payment.amountCents = tentative.amountCents;
                    if (PaymentContextStore.isGenericDirectionBankNotice(payment.rawText)) {
                        payment.type = tentative.type;
                    }
                    String migrateCategory = ClassificationRules.inferCategory(
                            payment.rawText, payment.sourceApp, payment.merchant, payment.type);
                    Transaction incomingMigrate = buildTransaction(payment, inferred, migrateCategory);
                    RecentPaymentGate.FusionMatch lateMatch = new RecentPaymentGate.FusionMatch(tentative, true, false);
                    if (applyFusionMatch(context, store, lateMatch, incomingMigrate, payment)) {
                        return true;
                    }
                }
            }
            return false;
        }
        String category = ClassificationRules.inferCategory(payment.rawText, payment.sourceApp, payment.merchant, payment.type);
        boolean usedTentativeWallet = false;
        String account = inferred;
        // 仅当每晚自动更新与余额宝自动计息均已开启且已配置余额宝基金时，忽略支付宝偶发的纯“余额宝收益到账”推送（排除转入成功页自带的“预计XX日收益到账”提示）
        if (InvestmentQuoteClient.isAutoSyncEnabled(context)
                && InvestmentQuoteClient.isYuebaoAutoAccrualEnabled(context)
                && store.yuebaoHolding() != null
                && "income".equals(payment.type)
                && payment.rawText != null
                && payment.rawText.contains("余额宝")
                && containsAny(payment.rawText, "收益到账", "昨日收益", "收益已发放", "收益入账")
                && !containsAny(payment.rawText, "转入", "转出", "提现", "充值", "付款方式", "开始计算收益", "预计")) {
            RecentPaymentGate.shouldSkipAndRemember(context, payment);
            store.logAutoRecord("duplicate", payment.sourceApp, payment.rawText,
                    "已开启余额宝按基金自动计息，跳过通知重复入账", payment.amountCents, 0L,
                    TransactionStore.ALIPAY_BALANCE_ACCOUNT, "");
            return true;
        }

        // 单条通知/结果页明确体现钱包提现到银行卡或银行卡转入余额宝/零钱（不要求 account 先确认）
        if (tryHandleSingleNoticeTransfer(context, store, payment, account)) {
            return true;
        }

        if (account == null || account.isEmpty() || "未确认账户".equals(account)) {
            if (payment.inferredAccountHint != null
                    && !payment.inferredAccountHint.isEmpty()
                    && !"未确认账户".equals(payment.inferredAccountHint)) {
                account = payment.inferredAccountHint;
            }
        }
        // 钱包通知（如“微信支付 已支付¥16.00”）到达时，先检查是否有先到的 0 金额银行动账提醒（如中行“借记卡动账提醒”）
        if (RecentPaymentGate.isWalletSource(payment)
                && (account == null || account.isEmpty() || "未确认账户".equals(account))) {
            RecentPaymentGate.PendingZeroBank pairedBank =
                    RecentPaymentGate.consumeMatchingPendingZeroAmountBank(context, payment);
            if (pairedBank != null && pairedBank.bankAccount != null && !pairedBank.bankAccount.isEmpty()) {
                account = pairedBank.bankAccount;
                payment.inferredAccountHint = pairedBank.bankAccount;
                payment.previewWalletAccount = null;
                payment.pairedBankChannel = pairedBank.bankChannel;
                if (pairedBank.rawText != null && !pairedBank.rawText.isEmpty()
                        && (payment.rawText == null || !payment.rawText.contains(pairedBank.rawText))) {
                    payment.rawText = (payment.rawText == null ? "" : payment.rawText + " ") + pairedBank.rawText;
                }
            }
        }
        if ((account == null || account.isEmpty() || "未确认账户".equals(account))
                && "refund".equals(payment.type)) {
            // 微信转账退还/原路退回通知往往只写“已原路退回/退回原支付方式”而不写银行名，
            // 优先从最近 30 天原消费/原转账账单继承原扣款账户（如中国银行），避免误落入微信零钱！
            String rawText = payment.rawText == null ? "" : payment.rawText;
            if (!containsAny(rawText, "退回零钱", "退还零钱", "退还至零钱", "退还到零钱", "退回至零钱", "退回到零钱")) {
                long refTime = payment.occurredAt > 0 ? payment.occurredAt : System.currentTimeMillis();
                Transaction origForAcct = store.findRefundOriginalCandidate(
                        "", payment.amountCents, payment.merchant, refTime,
                        containsAny(rawText, "红包"));
                if (origForAcct != null
                        && origForAcct.accountName != null
                        && !origForAcct.accountName.isEmpty()
                        && !"未确认账户".equals(origForAcct.accountName)
                        && !TransactionStore.isDerivedInvestmentAccount(origForAcct.accountName)) {
                    account = origForAcct.accountName;
                }
            }
        }
        // 宽限期（5秒）结束仍无银行动账通知：
        // 微信通知本身不会写“微信零钱”（只显示“微信支付 已支付¥XX”），此时默认归入“微信零钱”（支付宝归入“支付宝余额”），
        // 并标记为试探态，若后续 60~180 秒内仍有迟到的银行动账/短信到达，会自动原子回退零钱并迁移至银行卡！
        if ((account == null || account.isEmpty() || "未确认账户".equals(account))
                && allowPreviewWallet && RecentPaymentGate.isWalletSource(payment)) {
            if (payment.previewWalletAccount != null && !payment.previewWalletAccount.isEmpty()) {
                account = payment.previewWalletAccount;
                usedTentativeWallet = true;
            } else {
                String platform = RecentPaymentGate.walletPlatformOf(payment);
                if ("微信".equals(platform)) {
                    account = "微信零钱";
                    usedTentativeWallet = true;
                } else if ("支付宝".equals(platform)) {
                    account = "支付宝余额";
                    usedTentativeWallet = true;
                }
            }
        }

        if (account == null || account.isEmpty() || "未确认账户".equals(account)) {
            // 即使当前钱包通知/无障碍本身没带扣款账户，也要先检查是否能直接融合到已入账的同钱包或银行卡账单，
            // 彻底避免弹出多余的“微信待确认”通知。
            if (RecentPaymentGate.isWalletSource(payment)) {
                RecentPaymentGate.FusionMatch unconfirmedMatch =
                        RecentPaymentGate.findUnconfirmedWalletFusionMatch(context, store, payment);
                if (unconfirmedMatch != null) {
                    Transaction incomingStub = buildTransaction(payment, unconfirmedMatch.prior.accountName, category);
                    if (applyFusionMatch(context, store, unconfirmedMatch, incomingStub, payment)) {
                        RecentPaymentGate.markPendingWalletReminderConsumed(context, payment.notificationKey);
                        return true;
                    }
                }
            }
            return false;
        }

        // 1) 明确带黄金/积存金/买金/卖金关键词的通知优先进入黄金交易池（买金不计支出，卖金核销并计收益）
        int explicitGoldStatus = tryHandleGoldTradeNotification(context, store, payment, account, false);
        if (explicitGoldStatus == GOLD_HANDLED) {
            return true;
        }
        if (explicitGoldStatus == GOLD_NEEDS_CONFIRM) {
            if (!RecentPaymentGate.wasReminded(context, payment)) {
                RecentPaymentGate.markReminded(context, payment);
                NotificationHelper.showPending(context, payment);
            }
            return true;
        }

        // 2) 跨账户转账/充值配对优先于浙商隐式黄金推断，防止浙商跨行转账被误劫持为买卖金
        boolean walletOrTransit = "长安通互联互通卡".equals(account)
                || "微信零钱".equals(account)
                || "支付宝余额".equals(account);
        if ("income".equals(payment.type)
                && (PaymentContextStore.isBankSource(payment) || walletOrTransit)
                && containsAny(payment.rawText, "转账", "跨行", "增加", "充值", "转入", "提现", "入账", "到账")) {
            Transaction existingTransfer = findUnboundTransferForBankOrWallet(
                    context, store, account, false, payment);
            if (existingTransfer != null) {
                store.enrichTransferRawText(existingTransfer.id, payment.rawText);
                RecentPaymentGate.shouldSkipAndRemember(context, payment);
                RecentPaymentGate.rememberTransactionSource(context, existingTransfer.id, payment, account);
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

        // 反向跨账户转账/充值配对：银行扣款晚于转入方通知到达（先检查是否已存在该银行转出的内部转账，避免重复扣款！）
        if ("expense".equals(payment.type)
                && (PaymentContextStore.isBankSource(payment) || account.endsWith("银行"))) {
            Transaction existingOutTransfer = findUnboundTransferForBankOrWallet(
                    context, store, account, true, payment);
            if (existingOutTransfer != null) {
                store.enrichTransferRawText(existingOutTransfer.id, payment.rawText);
                RecentPaymentGate.shouldSkipAndRemember(context, payment);
                RecentPaymentGate.rememberTransactionSource(context, existingOutTransfer.id, payment, account);
                store.logAutoRecord("duplicate", payment.sourceApp, payment.rawText,
                        "已合并同笔内部转账银行转出通知：" + existingOutTransfer.accountName + " -> " + existingOutTransfer.targetAccountName,
                        payment.amountCents, existingOutTransfer.id, account, "");
                return true;
            }
            Transaction transfer = store.completeRecentBankTransferFrom(account, payment);
            if (transfer != null) {
                finalizePairedTransfer(context, store, transfer, payment, "跨账户转账反向配对");
                return true;
            }
        }

        // 3) 排除跨行转账与非黄金场景后，再对浙商银行整克匹配通知执行隐式黄金推断
        int implicitGoldStatus = tryHandleGoldTradeNotification(context, store, payment, account, true);
        if (implicitGoldStatus == GOLD_HANDLED) {
            return true;
        }

        boolean isBankMovement = PaymentContextStore.isBankSource(payment)
                || (!RecentPaymentGate.isWalletSource(payment) && ClassificationRules.isBankAccountName(account));
        if (isBankMovement && !SmartPurposePredictor.hasExplicitMerchant(payment.merchant, payment.sourceApp)) {
            String pendingMerchant = RecentPaymentGate.peekMatchingPendingWalletMerchant(context, payment);
            if (!pendingMerchant.isEmpty()) {
                payment.merchant = pendingMerchant;
                category = ClassificationRules.inferCategory(payment.rawText, payment.sourceApp, payment.merchant, payment.type);
            }
        }

        Transaction tx = buildTransaction(payment, account, category);

        boolean bankHasFreshPendingWallet = isBankMovement
                && RecentPaymentGate.hasMatchingUnconsumedPendingWalletReminder(context, payment);
        RecentPaymentGate.FusionMatch fusion = RecentPaymentGate.findFusionMatch(context, store, tx, payment);
        // 若刚有一笔未落库的同金额钱包提醒正等待配对，切勿把银行实扣误迁去覆盖更早那笔已落库的旧零钱账单
        if (fusion != null && fusion.migrateAccountToIncoming && bankHasFreshPendingWallet) {
            fusion = null;
        }
        if (fusion != null && applyFusionMatch(context, store, fusion, tx, payment)) {
            if (RecentPaymentGate.isWalletSource(payment)) {
                RecentPaymentGate.markPendingWalletReminderConsumed(context, payment.notificationKey);
            }
            return true;
        }

        // 智能退款原单关联（并防无障碍重复点开同一条退款详情页导致的重复记账）
        String refundHint = null;
        if ("refund".equals(tx.type)) {
            if (payment.notificationKey != null && payment.notificationKey.startsWith("access:")
                    && store.hasRecentRefundDuplicate(tx.amountCents, account, tx.occurredAt)) {
                RecentPaymentGate.shouldSkipAndRemember(context, payment);
                store.logAutoRecord("duplicate", payment.sourceApp, payment.rawText,
                        "已存在相同退款记录，跳过重复入账", payment.amountCents, 0L, account, "");
                return true;
            }
            Transaction orig = store.findRefundOriginalCandidate(
                    account, tx.amountCents, tx.merchant, tx.occurredAt,
                    containsAny(tx.rawText, "红包"));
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
        RecentPaymentGate.rememberTransactionSource(context, id, payment, account);
        if (payment.pairedBankChannel != null && !payment.pairedBankChannel.isEmpty()) {
            RecentPaymentGate.rememberRawChannel(context, id, payment.pairedBankChannel);
        }
        if (usedTentativeWallet) {
            RecentPaymentGate.markTentativeWallet(context, id);
        }
        if (RecentPaymentGate.isWalletSource(payment)) {
            RecentPaymentGate.markPendingWalletReminderConsumed(context, payment.notificationKey);
        }
        if (isBankMovement) {
            RecentPaymentGate.consumeMatchingPendingWalletReminders(context, tx, payment);
        }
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

    /**
     * 判断当前未立即落库的钱包事件是否应先走短暂延迟宽限（等待可能紧随其后的银行卡扣款通知）。
     */
    static boolean shouldDeferWalletPayment(TransactionStore store, ParsedPayment payment) {
        if (payment == null || payment.amountCents <= 0 || !RecentPaymentGate.isWalletSource(payment)) {
            return false;
        }
        String own = store.inferAccount(payment.rawText, payment.sourceApp);
        if (!"未确认账户".equals(own)) {
            return false;
        }
        return payment.inferredAccountHint == null
                || payment.inferredAccountHint.isEmpty()
                || "未确认账户".equals(payment.inferredAccountHint);
    }

    /**
     * 钱包宽限期结束后的统一收尾逻辑：
     * 1. 若宽限期内已被银行实扣通知核销，则静默结束；
     * 2. 否则重新尝试入账（此时允许来自支付前确认页的零钱预览落库，且标记为试探态供慢速银行短信后续校正）；
     * 3. 若仍无法确定账户，才发出单条待确认提醒（并保留可被迟到银行短信自动撤回的能力）。
     */
    static synchronized void finishDeferredWalletPayment(Context context, ParsedPayment payment, String recognizedLogMsg) {
        if (context == null || payment == null) return;
        if (RecentPaymentGate.isPendingWalletReminderConsumed(context, payment.notificationKey)) {
            return;
        }
        if (!SmartPurposePredictor.hasExplicitMerchant(payment.merchant, payment.sourceApp)) {
            String updatedMerchant = RecentPaymentGate.getPendingWalletReminderMerchant(context, payment.notificationKey);
            if (SmartPurposePredictor.hasExplicitMerchant(updatedMerchant, payment.sourceApp)) {
                payment.merchant = updatedMerchant;
            }
        }
        try (TransactionStore store = new TransactionStore(context)) {
            if (tryAutoSave(context, store, payment, true)) {
                RecentPaymentGate.markPendingWalletReminderConsumed(context, payment.notificationKey);
                return;
            }
            if (RecentPaymentGate.isPendingWalletReminderConsumed(context, payment.notificationKey)) {
                return;
            }
            if (RecentPaymentGate.wasReminded(context, payment)) {
                return;
            }
            RecentPaymentGate.markReminded(context, payment);
            RecentPaymentGate.markPendingWalletReminderShown(context, payment.notificationKey);
            String inferredAccount = store.inferAccount(payment.rawText, payment.sourceApp);
            store.logAutoRecord("recognized", payment.sourceApp, payment.rawText,
                    recognizedLogMsg, payment.amountCents, 0L,
                    "未确认账户".equals(inferredAccount) ? "" : inferredAccount,
                    payment.notificationKey == null ? "" : payment.notificationKey);
            NotificationHelper.showPending(context, payment);
        } catch (RuntimeException ignored) {
        }
    }

    /**
     * 判断是否为无金额的银行隐私动账推送（如中国银行“您有1条消息 借记卡动账提醒”），
     * 需要延迟 5 秒等待可能紧随其后的微信/支付宝已支付通知来补全金额，避免立刻弹出“金额待填写”。
     */
    static boolean shouldDeferZeroAmountBank(TransactionStore store, ParsedPayment payment) {
        if (payment == null || payment.amountCents > 0 || !PaymentContextStore.isBankSource(payment)) {
            return false;
        }
        String bankAccount = store.inferAccount(payment.rawText, payment.sourceApp);
        return bankAccount != null && !bankAccount.isEmpty() && !"未确认账户".equals(bankAccount);
    }

    static synchronized void finishDeferredZeroAmountBank(Context context, ParsedPayment payment) {
        if (context == null || payment == null) return;
        if (RecentPaymentGate.isPendingZeroAmountBankConsumed(context, payment.notificationKey)) {
            return;
        }
        try (TransactionStore store = new TransactionStore(context)) {
            if (tryAutoSave(context, store, payment, true)) {
                return;
            }
            if (RecentPaymentGate.isPendingZeroAmountBankConsumed(context, payment.notificationKey)) {
                return;
            }
            if (RecentPaymentGate.wasReminded(context, payment)) {
                return;
            }
            RecentPaymentGate.markReminded(context, payment);
            RecentPaymentGate.markPendingZeroAmountBankShown(context, payment.notificationKey);
            String inferredAccount = store.inferAccount(payment.rawText, payment.sourceApp);
            store.logAutoRecord("recognized", payment.sourceApp, payment.rawText,
                    "金额或账户待补全，已发出提醒", payment.amountCents, 0L,
                    "未确认账户".equals(inferredAccount) ? "" : inferredAccount,
                    payment.notificationKey == null ? "" : payment.notificationKey);
            NotificationHelper.showPending(context, payment);
        } catch (RuntimeException ignored) {
        }
    }

    private static Transaction buildTransaction(ParsedPayment payment, String account, String category) {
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
        return tx;
    }

    private static boolean applyFusionMatch(Context context, TransactionStore store,
                                            RecentPaymentGate.FusionMatch fusion,
                                            Transaction incoming, ParsedPayment payment) {
        Transaction prior = fusion.prior;
        String oldAccount = prior.accountName == null ? "" : prior.accountName;
        String oldMerchant = prior.merchant == null ? "" : prior.merchant;
        boolean ok = store.fuseTransactionById(
                prior.id, incoming, fusion.migrateAccountToIncoming, fusion.upgradeIncomeToRefund);
        if (!ok) return false;

        Transaction enriched = store.transactionById(prior.id);
        String finalAccount = enriched != null ? enriched.accountName : incoming.accountName;
        RecentPaymentGate.rememberTransactionSource(context, prior.id, payment, finalAccount);
        RecentPaymentGate.shouldSkipAndRemember(context, payment);
        if (fusion.migrateAccountToIncoming) {
            RecentPaymentGate.clearTentativeWallet(context, prior.id);
        }
        if (enriched != null && PaymentContextStore.isBankSource(payment)) {
            String extraMerchant = RecentPaymentGate.consumeMatchingPendingWalletReminders(context, enriched, payment);
            if (!extraMerchant.isEmpty()
                    && !SmartPurposePredictor.hasExplicitMerchant(enriched.merchant, enriched.sourceApp)) {
                Transaction patch = new Transaction();
                patch.amountCents = enriched.amountCents;
                patch.merchant = extraMerchant;
                patch.sourceApp = enriched.sourceApp;
                patch.accountName = enriched.accountName;
                store.fuseTransactionById(enriched.id, patch, false, false);
                enriched = store.transactionById(enriched.id);
            }
        }

        // 若补全出了明确商户且原账单仍待确认，检查是否已达高置信直接自动确认
        if (enriched != null && enriched.confirmStatus == Transaction.CONFIRM_PENDING
                && isAutoSaveEnabled(context)) {
            ParsedPayment mergedPayment = toParsedPayment(enriched, payment.sourcePackage);
            String mergedCat = "refund".equals(enriched.type) ? enriched.category
                    : ClassificationRules.inferCategory(enriched.rawText, enriched.sourceApp, enriched.merchant, enriched.type);
            SmartPurposePredictor.PurposeSuggestion high = SmartPurposePredictor.highConfidenceSuggestion(
                    context, store, mergedPayment, mergedCat);
            if (high != null && store.confirmTransaction(enriched.id, high.category, high.tag, null, false)) {
                NotificationHelper.cancelSmartConfirm(context, enriched);
                PaymentAccessibilityService.dismissSmartConfirm(enriched.id);
                enriched = store.transactionById(enriched.id);
                refreshWidgets(context);
                String msg = fusion.migrateAccountToIncoming
                        ? ("银行实扣校正账户（" + oldAccount + " -> " + finalAccount + "）并自动归类：" + high.category + " / " + high.tag)
                        : ("跨来源补全并自动归类：" + high.category + " / " + high.tag);
                store.logAutoRecord("saved", payment.sourceApp, payment.rawText,
                        msg, payment.amountCents, prior.id, finalAccount, "");
                if (enriched != null) {
                    NotificationHelper.showAutoSaved(context, enriched,
                            fusion.migrateAccountToIncoming ? "已自动校正扣款账户" : null);
                }
                return true;
            }
        }

        refreshWidgets(context);
        boolean merchantImproved = enriched != null
                && SmartPurposePredictor.hasExplicitMerchant(enriched.merchant, enriched.sourceApp)
                && !enriched.merchant.equals(oldMerchant);
        if (enriched != null) {
            if (enriched.confirmStatus == Transaction.CONFIRM_PENDING) {
                if (fusion.migrateAccountToIncoming || merchantImproved) {
                    presentPending(context, store, enriched);
                }
            } else if (fusion.migrateAccountToIncoming) {
                NotificationHelper.showAutoSaved(context, enriched, "已自动校正扣款账户");
            }
        }
        String logMsg = fusion.migrateAccountToIncoming
                ? ("银行实扣校正账户：" + oldAccount + " -> " + finalAccount + "，未重复扣款")
                : "跨来源补全已有账单，未重复入账";
        store.logAutoRecord("saved", payment.sourceApp, payment.rawText, logMsg,
                payment.amountCents, prior.id, finalAccount, "");
        return true;
    }

    private static void finalizePairedTransfer(Context context, TransactionStore store,
                                               Transaction transfer, ParsedPayment payment, String logPrefix) {
        String keepTag = (transfer.confirmTag != null && !transfer.confirmTag.trim().isEmpty())
                ? transfer.confirmTag.trim() : "转账";
        if (transfer.confirmStatus == Transaction.CONFIRM_PENDING) {
            store.confirmTransaction(transfer.id, "转账", keepTag, null, false);
            transfer.confirmStatus = Transaction.CONFIRM_CONFIRMED;
            transfer.confirmTag = keepTag;
            NotificationHelper.cancelSmartConfirm(context, transfer);
            PaymentAccessibilityService.dismissSmartConfirm(transfer.id);
        }
        String noticeAccount = resolveNoticeAccountForTransfer(transfer.accountName, transfer.targetAccountName, payment);
        RecentPaymentGate.shouldSkipAndRemember(context, payment);
        RecentPaymentGate.rememberTransactionSource(context, transfer.id, payment, noticeAccount);
        refreshWidgets(context);
        store.logAutoRecord("saved", payment.sourceApp, payment.rawText,
                logPrefix + "：" + transfer.accountName + " -> " + transfer.targetAccountName,
                payment.amountCents, transfer.id, noticeAccount, "");
        NotificationHelper.showAutoSaved(context, transfer, "已自动配对内部转账");
    }

    private static String resolveNoticeAccountForTransfer(String fromAccount, String toAccount, ParsedPayment payment) {
        if (payment == null) return fromAccount == null ? "" : fromAccount;
        String platform = RecentPaymentGate.walletPlatformOf(payment);
        if ("支付宝".equals(platform)) return TransactionStore.ALIPAY_BALANCE_ACCOUNT;
        if ("微信".equals(platform)) return "微信零钱";
        if (PaymentContextStore.isBankSource(payment)) {
            if (ClassificationRules.isBankAccountName(payment.sourceApp)) {
                return payment.sourceApp;
            }
            String inferred = ClassificationRules.inferAccount(payment.rawText, payment.sourceApp);
            if (ClassificationRules.isBankAccountName(inferred)) {
                return inferred;
            }
            if (ClassificationRules.isBankAccountName(fromAccount) && !ClassificationRules.isBankAccountName(toAccount)) {
                return fromAccount;
            }
            if (ClassificationRules.isBankAccountName(toAccount) && !ClassificationRules.isBankAccountName(fromAccount)) {
                return toAccount;
            }
            return "income".equals(payment.type) ? (toAccount == null ? "" : toAccount) : (fromAccount == null ? "" : fromAccount);
        }
        return fromAccount == null ? "" : fromAccount;
    }

    private static boolean tryHandleSingleNoticeTransfer(Context context, TransactionStore store,
                                                         ParsedPayment payment, String inferredAccount) {
        String raw = payment.rawText == null ? "" : payment.rawText;
        if (containsAny(raw, "失败", "未成功", "撤销", "已取消", "退回", "处理中", "审核中", "预约",
                "信用卡还款", "还信用卡", "花呗还款", "借呗还款", "网商贷还款")) {
            return false;
        }
        String platform = RecentPaymentGate.walletPlatformOf(payment);
        long occurredAt = payment.occurredAt > 0 ? payment.occurredAt : System.currentTimeMillis();

        boolean isWithdraw = containsAny(raw,
                "提现", "转出到", "转出至", "余额宝转出", "零钱转出", "提现到", "提现至",
                "转出申请已提交", "提现申请已提交", "已提交转出申请")
                || (containsAny(raw, "转出成功", "成功转出")
                && (containsAny(raw, "余额宝", "零钱", "银行", "到账")
                || "微信".equals(platform) || "支付宝".equals(platform)));
        boolean isYuebaoTopUp = !isWithdraw && (containsAny(raw,
                "转入余额宝", "余额宝转入", "存入余额宝", "余额宝存入", "充值余额宝", "余额宝充值",
                "已转入余额宝", "余额宝转入成功")
                || ("支付宝".equals(platform)
                && containsAny(raw, "转入成功", "成功转入", "已转入", "存入成功", "充值成功")
                && (raw.contains("余额宝")
                || containsAny(raw, "开始计算收益", "计算收益", "收益到账", "付款方式", "资金来源")
                || extractMentionedBank(raw) != null)));
        boolean isWechatTopUp = !isWithdraw && containsAny(raw, "零钱充值", "充值零钱", "转入零钱", "零钱通转入", "转入零钱通")
                && !containsAny(raw, "红包", "转账收款", "收到转账");

        if (!isYuebaoTopUp && !isWechatTopUp && !isWithdraw) {
            return false;
        }

        String fromAccount = null;
        String toAccount = null;
        String tag = "转账";
        RecentPaymentGate.PendingZeroBank consumedZeroBank = null;

        if (isYuebaoTopUp && !isWithdraw) {
            toAccount = TransactionStore.ALIPAY_BALANCE_ACCOUNT;
            tag = "转入余额宝";
            fromAccount = resolveBankForTransfer(raw, payment, inferredAccount);
            if (fromAccount == null) {
                // 支付宝余额 -> 余额宝（同账户内流转）不重复记收入或转账
                String methodField = ClassificationRules.extractPaymentMethodText(raw);
                if (containsAny(methodField, "支付宝余额", "账户余额")
                        || containsAny(raw, "从支付宝余额转入", "余额自动转入余额宝", "支付宝余额转入余额宝")) {
                    RecentPaymentGate.shouldSkipAndRemember(context, payment);
                    store.logAutoRecord("duplicate", payment.sourceApp, raw,
                            "支付宝余额转入余额宝（同账户内部流转，不重复增减余额）",
                            payment.amountCents, 0L, TransactionStore.ALIPAY_BALANCE_ACCOUNT, "");
                    return true;
                }
                consumedZeroBank = RecentPaymentGate.consumeAnyPendingZeroAmountBankForWalletTransfer(
                        context, "支付宝", occurredAt, true);
                if (consumedZeroBank != null) {
                    fromAccount = consumedZeroBank.bankAccount;
                }
            }
        } else if (isWechatTopUp && !isWithdraw) {
            toAccount = "微信零钱";
            tag = "零钱充值";
            fromAccount = resolveBankForTransfer(raw, payment, inferredAccount);
            if (fromAccount == null) {
                consumedZeroBank = RecentPaymentGate.consumeAnyPendingZeroAmountBankForWalletTransfer(
                        context, "微信", occurredAt, true);
                if (consumedZeroBank != null) {
                    fromAccount = consumedZeroBank.bankAccount;
                }
            }
        } else if (isWithdraw) {
            tag = "提现";
            if ((containsAny(raw, "零钱提现", "零钱转出", "微信零钱") && containsAny(raw, "提现", "转出"))
                    || ("微信".equals(platform) && containsAny(raw, "提现", "转出成功", "成功转出", "转出到", "转出至", "转出申请"))) {
                fromAccount = "微信零钱";
                toAccount = resolveBankForTransfer(raw, payment, inferredAccount);
                if (toAccount == null) {
                    consumedZeroBank = RecentPaymentGate.consumeAnyPendingZeroAmountBankForWalletTransfer(
                            context, "微信", occurredAt, false);
                    if (consumedZeroBank != null) toAccount = consumedZeroBank.bankAccount;
                }
            } else if (containsAny(raw, "支付宝提现", "余额宝提现", "余额提现", "余额宝转出", "从余额宝转出")
                    || ("支付宝".equals(platform) && containsAny(raw,
                    "转出成功", "成功转出", "提现成功", "转出申请已提交", "提现申请已提交", "已提交转出申请", "转出到", "转出至"))
                    || (raw.contains("余额宝") && containsAny(raw, "转出成功", "成功转出", "提现成功"))) {
                fromAccount = TransactionStore.ALIPAY_BALANCE_ACCOUNT;
                toAccount = resolveBankForTransfer(raw, payment, inferredAccount);
                if (toAccount == null) {
                    String methodField = ClassificationRules.extractPaymentMethodText(raw);
                    if (containsAny(raw, "转出到支付宝余额", "转出至支付宝余额", "转出到余额")
                            || containsAny(methodField, "支付宝余额")) {
                        RecentPaymentGate.shouldSkipAndRemember(context, payment);
                        store.logAutoRecord("duplicate", payment.sourceApp, raw,
                                "余额宝转出至支付宝余额（同账户内部流转，不重复增减余额）",
                                payment.amountCents, 0L, TransactionStore.ALIPAY_BALANCE_ACCOUNT, "");
                        return true;
                    }
                    consumedZeroBank = RecentPaymentGate.consumeAnyPendingZeroAmountBankForWalletTransfer(
                            context, "支付宝", occurredAt, false);
                    if (consumedZeroBank != null) toAccount = consumedZeroBank.bankAccount;
                }
            }
        }

        if (fromAccount == null || toAccount == null || fromAccount.equals(toAccount)) {
            return false;
        }

        // 若另一端已先落库（无论银行先到还是钱包先到），优先双向原子配对升级，绝不重复扣款或加账
        if (isYuebaoTopUp || isWechatTopUp) {
            Transaction paired = store.completeRecentBankTransferToWallet(fromAccount, toAccount, payment);
            if (paired == null) {
                paired = store.completeRecentWalletTopUpIncomeFromBank(fromAccount, toAccount, payment);
            }
            if (paired != null) {
                NotificationHelper.cancelSmartConfirm(context, paired);
                PaymentAccessibilityService.dismissSmartConfirm(paired.id);
                finalizePairedTransfer(context, store, paired, payment, tag + "自动配对");
                return true;
            }
        } else {
            Transaction paired = store.completeRecentWalletWithdrawExpenseToBank(fromAccount, toAccount, payment);
            if (paired == null) {
                paired = store.completeRecentBankTransferFrom(fromAccount, toAccount, payment);
            }
            if (paired != null) {
                NotificationHelper.cancelSmartConfirm(context, paired);
                PaymentAccessibilityService.dismissSmartConfirm(paired.id);
                finalizePairedTransfer(context, store, paired, payment, "提现转账自动配对");
                return true;
            }
        }

        String noticeAccount = resolveNoticeAccountForTransfer(fromAccount, toAccount, payment);
        // 仅在转出/转入账户完全一致、订单号不冲突且来源渠道尚未登记时合并（防止吞掉同额独立第二笔转账）
        for (Transaction candidate : store.findRecentTransfers(toAccount, false, payment.amountCents, occurredAt)) {
            if (!fromAccount.equals(candidate.accountName)) continue;
            if (RecentPaymentGate.hasConflictingOrder(candidate.rawText, raw)) continue;
            if (RecentPaymentGate.hasSource(context, candidate.id, payment, noticeAccount)) continue;
            store.enrichTransferRawText(candidate.id, raw);
            RecentPaymentGate.shouldSkipAndRemember(context, payment);
            RecentPaymentGate.rememberTransactionSource(context, candidate.id, payment, noticeAccount);
            store.logAutoRecord("duplicate", payment.sourceApp, raw,
                    "已合并同笔内部转账跨渠道记录：" + fromAccount + " -> " + toAccount,
                    payment.amountCents, candidate.id, noticeAccount, "");
            return true;
        }

        // 核销同银行正在等待的 0 金额动账提醒（如中行“借记卡动账提醒”）
        String bankLeg = ClassificationRules.isBankAccountName(fromAccount) ? fromAccount : toAccount;
        if (consumedZeroBank == null && ClassificationRules.isBankAccountName(bankLeg)) {
            consumedZeroBank = RecentPaymentGate.consumeMatchingPendingZeroAmountBankForBank(
                    context, bankLeg, occurredAt);
        }

        Transaction tx = new Transaction();
        tx.type = "transfer";
        tx.amountCents = payment.amountCents;
        tx.sourceApp = payment.sourceApp;
        tx.accountName = fromAccount;
        tx.targetAccountName = toAccount;
        tx.category = "转账";
        tx.confirmTag = tag;
        tx.tags = tag;
        tx.merchant = toAccount;
        tx.note = raw;
        tx.rawText = raw;
        tx.notificationKey = payment.notificationKey;
        tx.occurredAt = occurredAt;
        tx.createdAt = System.currentTimeMillis();
        tx.confirmStatus = Transaction.CONFIRM_CONFIRMED;
        long id = store.insert(tx);
        if (id <= 0) return store.hasNotificationKey(payment.notificationKey);
        tx.id = id;
        RecentPaymentGate.shouldSkipAndRemember(context, payment);
        RecentPaymentGate.rememberTransactionSource(context, id, payment, noticeAccount);
        if (consumedZeroBank != null && consumedZeroBank.bankChannel != null && !consumedZeroBank.bankChannel.isEmpty()) {
            RecentPaymentGate.rememberRawChannel(context, id, consumedZeroBank.bankChannel);
        }
        refreshWidgets(context);
        store.logAutoRecord("saved", payment.sourceApp, raw,
                "自动识别内部转账（" + tag + "）：" + fromAccount + " -> " + toAccount,
                payment.amountCents, id, fromAccount, "");
        NotificationHelper.showAutoSaved(context, tx);
        return true;
    }

    private static String resolveBankForTransfer(String raw, ParsedPayment payment, String inferredAccount) {
        String bank = extractMentionedBank(raw);
        if (bank != null) return bank;
        if (ClassificationRules.isBankAccountName(payment.inferredAccountHint)) return payment.inferredAccountHint;
        if (ClassificationRules.isBankAccountName(inferredAccount)) return inferredAccount;
        // 兼容用户在账户列表中手动添加的非 21 家主流银行（排除钱包/未确认账户）
        if (inferredAccount != null && !inferredAccount.isEmpty()
                && !"未确认账户".equals(inferredAccount)
                && !"微信零钱".equals(inferredAccount)
                && !TransactionStore.ALIPAY_BALANCE_ACCOUNT.equals(inferredAccount)
                && !"长安通互联互通卡".equals(inferredAccount)
                && !TransactionStore.isDerivedInvestmentAccount(inferredAccount)) {
            return inferredAccount;
        }
        return null;
    }

    /**
     * 为晚到的银行或钱包通知匹配最近 5 分钟内同账户同方向且尚未绑定该端渠道的内部转账，
     * 防止「支付宝转入余额宝成功」先建内部转账后，晚到 2 秒的银行扣款通知再记一笔重复支出。
     */
    private static Transaction findUnboundTransferForBankOrWallet(Context context, TransactionStore store,
                                                                  String account, boolean asSource,
                                                                  ParsedPayment payment) {
        if (payment == null || account == null || account.isEmpty() || payment.amountCents <= 0) return null;
        String raw = payment.rawText == null ? "" : payment.rawText;
        boolean incomingIsBank = PaymentContextStore.isBankSource(payment)
                || ClassificationRules.isBankAccountName(account);
        if (incomingIsBank && RecentPaymentGate.bankIsOfflinePhysicalCard(raw)) {
            return null;
        }
        long occurredAt = payment.occurredAt > 0 ? payment.occurredAt : System.currentTimeMillis();
        for (Transaction candidate : store.findRecentTransfers(account, asSource, payment.amountCents, occurredAt)) {
            if (isIncompatibleWithTransfer(candidate, asSource, payment)) continue;
            // 按精确通道（bank_app:某银行 vs bank_sms:某银行 / 钱包:notify vs 钱包:access）去重：
            // 同一笔转账的银行 App 推送 + 银行短信可以安全合并，而同通道的第二笔独立转账不会被误吞
            if (RecentPaymentGate.hasSource(context, candidate.id, payment, account)) continue;
            return candidate;
        }
        return null;
    }

    /**
     * 校验一条银行/钱包通知是否与已存在的同金额内部转账流水冲突，
     * 防止在 5 分钟内发生同金额独立消费短信（如星巴克/美团消费或微信快捷支付）被误吞进银行间/余额宝转账。
     */
    static boolean isIncompatibleWithTransfer(Transaction candidate, boolean asSource, ParsedPayment payment) {
        if (candidate == null || payment == null) return true;
        String raw = payment.rawText == null ? "" : payment.rawText;
        if (RecentPaymentGate.hasConflictingOrder(candidate.rawText, raw)) {
            return true;
        }
        String peer = asSource ? candidate.targetAccountName : candidate.accountName;
        String merchant = payment.merchant == null ? "" : payment.merchant.trim();
        boolean hasMerchant = SmartPurposePredictor.hasExplicitMerchant(merchant, payment.sourceApp);
        if (hasMerchant && !isTransferCompatibleMerchant(merchant, candidate.accountName, candidate.targetAccountName)) {
            return true;
        }
        boolean incomingIsBank = PaymentContextStore.isBankSource(payment)
                || ClassificationRules.isBankAccountName(asSource ? candidate.accountName : candidate.targetAccountName);
        if (!incomingIsBank) {
            return false;
        }
        if (RecentPaymentGate.bankIsOfflinePhysicalCard(raw)) {
            return true;
        }
        // 明确商户消费类短信绝不合并到任何内部转账
        if (containsAny(raw, "扫码消费", "网上消费", "POS消费", "刷卡消费", "商户消费", "消费支出", "零售消费",
                "美团", "饿了么", "星巴克", "瑞幸", "肯德基", "麦当劳", "滴滴", "京东", "拼多多", "抖音", "淘宝", "天猫", "超市", "餐饮")) {
            return true;
        }
        if (TransactionStore.ALIPAY_BALANCE_ACCOUNT.equals(peer)) {
            if (RecentPaymentGate.bankMentionsOtherPlatform(raw, "支付宝")) return true;
            if (raw.contains("消费") && !containsAny(raw, "余额宝", "转入", "转出", "提现", "充值")) return true;
        } else if ("微信零钱".equals(peer)) {
            if (RecentPaymentGate.bankMentionsOtherPlatform(raw, "微信")) return true;
            if (raw.contains("消费") && !containsAny(raw, "零钱", "提现", "充值", "转入", "转出")) return true;
        } else if (TransactionStore.isDerivedInvestmentAccount(peer)) {
            if (containsAny(raw, "消费", "支付宝", "财付通", "微信", "快捷支付", "扫码")) return true;
        } else if (ClassificationRules.isBankAccountName(peer)) {
            // 银行间内部转账不会走第三方消费/钱包快捷支付渠道
            if (containsAny(raw, "消费", "扫码", "快捷支付", "支付宝", "财付通", "微信", "云闪付", "商户")) {
                return true;
            }
            // 若银行短信明确提到了第三方其他银行，也不应合并到 peer 银行的转账
            String mentioned = ClassificationRules.extractBankForTransfer(raw);
            String selfAccount = asSource ? candidate.accountName : candidate.targetAccountName;
            if (mentioned != null && !mentioned.equals(peer) && !mentioned.equals(selfAccount)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isTransferCompatibleMerchant(String merchant, String fromAccount, String toAccount) {
        if (merchant == null || merchant.isEmpty()) return true;
        if (merchant.equals(fromAccount) || merchant.equals(toAccount)) return true;
        if (fromAccount != null && !fromAccount.isEmpty() && (merchant.contains(fromAccount) || fromAccount.contains(merchant))) {
            return true;
        }
        if (toAccount != null && !toAccount.isEmpty() && (merchant.contains(toAccount) || toAccount.contains(merchant))) {
            return true;
        }
        boolean involvesAlipay = TransactionStore.ALIPAY_BALANCE_ACCOUNT.equals(fromAccount)
                || TransactionStore.ALIPAY_BALANCE_ACCOUNT.equals(toAccount);
        boolean involvesWechat = "微信零钱".equals(fromAccount) || "微信零钱".equals(toAccount);
        boolean involvesGold = TransactionStore.isDerivedInvestmentAccount(fromAccount)
                || TransactionStore.isDerivedInvestmentAccount(toAccount);
        if (involvesAlipay && containsAny(merchant, "支付宝", "余额宝", "蚂蚁", "天弘", "网商")) return true;
        if (involvesWechat && containsAny(merchant, "微信", "财付通", "零钱")) return true;
        if (involvesGold && containsAny(merchant, "黄金", "积存金", "贵金属", "浙商")) return true;
        return containsAny(merchant, "转账", "跨行", "网联", "银联", "提现", "充值", "银行");
    }

    private static String extractMentionedBank(String raw) {
        return ClassificationRules.extractBankForTransfer(raw);
    }

    static void checkBudgetAlerts(Context context, TransactionStore store, Transaction tx) {
        if (context == null || store == null || tx == null || !"expense".equals(tx.type)) return;
        long now = System.currentTimeMillis();
        long[] month = TransactionStore.monthRange(now);
        if (tx.confirmStatus == Transaction.CONFIRM_IGNORED || tx.occurredAt < month[0] || tx.occurredAt >= month[1]) return;
        String ym = new SimpleDateFormat("yyyyMM", Locale.CHINA).format(new Date(now));
        checkOneBudget(context, store, ym, "总预算", now);
        String category = Purpose.clean(tx.category);
        if (!"总预算".equals(category)) checkOneBudget(context, store, ym, category.isEmpty() ? "其它" : category, now);
    }

    private static void checkOneBudget(Context context, TransactionStore store, String ym, String scope, long now) {
        TransactionStore.BudgetProgress bp = store.currentMonthBudgetProgress(scope, now);
        if (bp == null || bp.budgetCents <= 0) return;
        int threshold = bp.alertThreshold > 0 && bp.alertThreshold <= 100 ? bp.alertThreshold : 80;
        if (bp.overBudget) {
            if (SmartRuleStore.markBudgetAlertIfNeeded(context, ym + ":" + scope + ":100")) {
                NotificationHelper.showBudgetAlert(context,
                        "预算超支提醒 · " + scope,
                        "本月净支出 ¥" + PaymentParser.formatMoney(bp.spentCents)
                                + "，超出预算 ¥" + PaymentParser.formatMoney(bp.spentCents - bp.budgetCents));
            }
        } else if (bp.percent >= threshold) {
            if (SmartRuleStore.markBudgetAlertIfNeeded(context, ym + ":" + scope + ":" + threshold)) {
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
                                                      ParsedPayment payment, String account,
                                                      boolean implicitZheshangOnly) {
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
        if (implicitZheshangOnly) {
            if (!zheshangDefaultGold) return GOLD_NOT_APPLICABLE;
        } else {
            if (!explicitGold) return GOLD_NOT_APPLICABLE;
        }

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
                : ("gold:" + direction + ":" + payment.amountCents + ":" + occurredAt + ":" + (raw.hashCode() & 0x7fffffff));

        TransactionStore.GoldTradeResult res = store.applyGoldTradeTransaction(
                0L, bankAccount, isBuy, payment.amountCents, explicitGrams,
                distinctSource, raw, payment.notificationKey, occurredAt, dedupeKey,
                implicitZheshangOnly, 0L);
        if (!res.success) {
            if (implicitZheshangOnly) return GOLD_NOT_APPLICABLE;
            if (!RecentPaymentGate.wasReminded(context, payment)) {
                store.logAutoRecord("recognized", distinctSource, raw,
                        "黄金交易待确认：" + res.errorMessage, payment.amountCents, 0L, bankAccount, dedupeKey);
            }
            return GOLD_NEEDS_CONFIRM;
        }

        RecentPaymentGate.shouldSkipAndRemember(context, payment);
        if (res.transactionId > 0) {
            RecentPaymentGate.rememberTransactionSource(context, res.transactionId, payment, bankAccount);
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
        String profitHint = null;
        if (isSell && res.realizedProfitCents != 0L) {
            String sign = res.realizedProfitCents >= 0 ? "+" : "-";
            profitHint = "平仓收益 " + sign + "¥" + PaymentParser.formatMoney(Math.abs(res.realizedProfitCents)) + "（已计入收入）";
        }
        store.logAutoRecord("saved", distinctSource, raw,
                (isSell ? "自动卖金 " : "自动买金 ") + gramLabel + "："
                        + (isSell ? "黄金交易池 → " + bankAccount : bankAccount + " → 黄金交易池（不计支出）")
                        + (profitHint == null ? "" : " · " + profitHint),
                payment.amountCents, res.transactionId, bankAccount, dedupeKey);
        if (tx != null) {
            NotificationHelper.showAutoSaved(context, tx, profitHint);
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
        if (containsAny(raw, "微信", "财付通", "支付宝", "余额宝", "淘宝", "天猫", "美团", "饿了么",
                "超市", "餐饮", "工资", "社保", "公积金", "话费", "电费", "水费", "燃气",
                "地铁", "公交", "跨行", "他行", "转账", "提现", "充值", "退款",
                "房租", "物业", "保险", "车贷", "房贷", "信用卡还款", "还款", "基金")) {
            return true;
        }
        String otherBank = ClassificationRules.matchBankInText(raw == null ? "" : raw.replace("浙商银行", "").replace("浙商", ""));
        return otherBank != null && !"浙商银行".equals(otherBank);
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
