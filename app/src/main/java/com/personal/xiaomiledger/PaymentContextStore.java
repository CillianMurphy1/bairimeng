package com.personal.xiaomiledger;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;

/** Independent wallet contexts, always timestamped with wall clock at observation time. */
final class PaymentContextStore {
    private static final String PREFS = "payment_context_v2";
    private static final long MAX_AGE_MS = 180000L;
    private static final long PREVIEW_WALLET_MAX_AGE_MS = 30000L;
    private static final long ZERO_AMOUNT_BANK_WINDOW_MS = 30000L;
    private static final long SHORT_SAME_AMOUNT_BANK_WINDOW_MS = 30000L;

    private PaymentContextStore() {}

    static synchronized void rememberIfUseful(Context context, String packageName, String rawText, long occurredAt) {
        rememberIfUseful(context, packageName, rawText, occurredAt, false);
    }

    static synchronized void rememberIfUseful(Context context, String packageName, String rawText,
                                              long occurredAt, boolean fromResult) {
        String platform = platform(packageName);
        if (platform.isEmpty() || rawText == null || rawText.isEmpty()) return;
        String raw = rawText.replaceAll("\\s+", " ").trim();
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();

        // 当用户打开“选择/更换支付方式”列表页时，屏幕上同时展示零钱与多张银行卡，
        // 必须立刻作废之前缓存的预览账户（避免默认“零钱”污染后续切卡后的成功页）。
        if (!fromResult && ClassificationRules.isPaymentMethodPickerScreen(raw)) {
            prefs.edit()
                    .putBoolean(platform + ".switched", true)
                    .putLong(platform + ".switched_at", now)
                    .putString(platform + ".account", "未确认账户")
                    .putBoolean(platform + ".explicit_wallet", false)
                    .putBoolean(platform + ".from_result", false)
                    .apply();
            return;
        }

        if (!fromResult && containsAny(raw, "松开刷新", "下拉刷新", "扫一扫", "收付款",
                "基金详情", "收益明细", "资金明细", "总金额", "可用金额", "昨日收益", "累计收益")) {
            return;
        }
        if (!containsAny(raw, "支付", "付款", "消费", "转账", "收款", "确认收款", "到账", "退款", "红包",
                "付款方式", "支付方式", "卡号", "交易详情", "资金来源", "余额宝", "转入", "转出", "提现", "充值",
                "提交订单", "确认订单", "实付款", "实付")) return;

        String account;
        try (TransactionStore store = new TransactionStore(context)) {
            account = store.inferAccount(raw, platform);
        }
        boolean explicitWallet = ClassificationRules.hasExplicitWalletProof(raw, account);

        ParsedPayment parsed = fromResult
                ? PaymentParser.parseRawText(packageName, raw, now)
                : PaymentParser.parsePaymentPreviewContext(packageName, raw, now);
        if (parsed == null || parsed.amountCents <= 0) {
            // 淘宝“支付成功”页本身未展示金额时，若刚从提交订单/支付宝内嵌收银台跳转而来，继承已有金额并升级为结果态
            if (fromResult && "淘宝".equals(platform)
                    && parsed != null && parsed.amountCents == 0L) {
                long prevSeen = prefs.getLong(platform + ".seen", 0L);
                long prevAmt = prefs.getLong(platform + ".amount", 0L);
                long cashierAt = prefs.getLong(platform + ".cashier_at", 0L);
                if (prevAmt > 0 && now - prevSeen >= 0 && now - prevSeen <= ZERO_AMOUNT_BANK_WINDOW_MS
                        && cashierAt > 0 && now - cashierAt >= 0 && now - cashierAt <= ZERO_AMOUNT_BANK_WINDOW_MS) {
                    SharedPreferences.Editor editor = prefs.edit()
                            .putLong(platform + ".seen", now)
                            .putBoolean(platform + ".from_result", true)
                            .putString(platform + ".raw", raw);
                    if (!"未确认账户".equals(account)) {
                        editor.putString(platform + ".account", account)
                                .putBoolean(platform + ".explicit_wallet", explicitWallet);
                    }
                    editor.apply();
                    return;
                }
            }
            // 预览页切换付款方式后若仅刷新了“付款方式：XX银行”片段（未包含金额），更新已有新鲜上下文的账户
            if (!fromResult
                    && ClassificationRules.hasExplicitPaymentMethodField(raw)
                    && !"未确认账户".equals(account)) {
                long prevSeen = prefs.getLong(platform + ".seen", 0L);
                long prevAmt = prefs.getLong(platform + ".amount", 0L);
                if (prevAmt > 0 && now - prevSeen >= 0 && now - prevSeen <= PREVIEW_WALLET_MAX_AGE_MS) {
                    prefs.edit()
                            .putLong(platform + ".seen", now)
                            .putString(platform + ".account", account)
                            .putBoolean(platform + ".explicit_wallet", explicitWallet)
                            .putBoolean(platform + ".from_result", false)
                            .putBoolean(platform + ".switched", false)
                            .apply();
                }
            }
            return;
        }

        // 若当前为支付结果页/通知且本身未带账户，保留同金额刚缓存的明确银行卡信息（但绝不继承被切换作废的零钱预览）
        String prevAccount = prefs.getString(platform + ".account", "");
        long prevSeen = prefs.getLong(platform + ".seen", 0L);
        long prevAmount = prefs.getLong(platform + ".amount", 0L);
        boolean prevSwitched = prefs.getBoolean(platform + ".switched", false);
        boolean prevExplicitWallet = prefs.getBoolean(platform + ".explicit_wallet", false);
        boolean sameFreshPayment = prevSeen > 0 && now - prevSeen >= 0 && now - prevSeen <= MAX_AGE_MS
                && prevAmount == parsed.amountCents;

        String effectiveAccount = account;
        boolean effectiveExplicitWallet = explicitWallet;
        boolean effectiveFromResult = fromResult;
        boolean effectiveSwitched = prevSwitched && !"未确认账户".equals(account) ? false : prevSwitched;

        if ("未确认账户".equals(account)) {
            if (sameFreshPayment && ClassificationRules.isBankAccountName(prevAccount)) {
                effectiveAccount = prevAccount;
                effectiveExplicitWallet = false;
            } else if (fromResult && sameFreshPayment
                    && RecentPaymentGate.isWalletAccountForPlatform(prevAccount, platform)
                    && !prevSwitched && prevExplicitWallet
                    && now - prevSeen <= PREVIEW_WALLET_MAX_AGE_MS) {
                // 结果页本身没有写零钱，仅来自预览页的零钱保持 from_result=false 标记为试探态
                effectiveAccount = prevAccount;
                effectiveExplicitWallet = true;
                effectiveFromResult = false;
            }
        } else {
            effectiveSwitched = false;
        }

        String merchant = safe(parsed.merchant);
        if (!SmartPurposePredictor.hasExplicitMerchant(merchant, platform) && sameFreshPayment) {
            String prevMerchant = prefs.getString(platform + ".merchant", "");
            if (SmartPurposePredictor.hasExplicitMerchant(prevMerchant, platform)) {
                merchant = prevMerchant;
            }
        }

        SharedPreferences.Editor editor = prefs.edit()
                .putLong(platform + ".seen", now)
                .putLong(platform + ".amount", parsed.amountCents)
                .putString(platform + ".account", effectiveAccount)
                .putString(platform + ".merchant", merchant)
                .putString(platform + ".type", safe(parsed.type))
                .putString(platform + ".raw", raw)
                .putBoolean(platform + ".from_result", effectiveFromResult)
                .putBoolean(platform + ".explicit_wallet", effectiveExplicitWallet)
                .putBoolean(platform + ".switched", effectiveSwitched);
        // 若用户在确认订单页修改了商品/数量导致金额变化（且当前并非收银台），清空旧收银台进入标记，避免未点支付误匹配
        boolean isCashierSheet = containsAny(raw, "确认付款", "立即付款", "立即支付", "确认支付",
                "确认并付款", "支付宝付款", "付款方式", "支付方式", "支付密码", "指纹", "面容", "免密支付");
        if (!fromResult && !isCashierSheet && prevAmount > 0 && prevAmount != parsed.amountCents) {
            editor.remove(platform + ".cashier_at");
        }
        editor.apply();
    }

    /** 记录用户已从订单确认页真正进入支付宝/淘宝支付收银台（哪怕收银台窗口开启 FLAG_SECURE 无文本）。 */
    static synchronized void markCashierEntered(Context context, String platform, long now) {
        if (context == null || platform == null || platform.isEmpty()) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit().putLong(platform + ".cashier_at", now);
        long prevSeen = prefs.getLong(platform + ".seen", 0L);
        long prevAmt = prefs.getLong(platform + ".amount", 0L);
        if (prevAmt > 0 && prevSeen > 0 && now - prevSeen >= 0 && now - prevSeen <= 60_000L) {
            editor.putLong(platform + ".seen", now);
        }
        editor.apply();
    }

    static synchronized boolean hasEnteredCashierRecently(Context context, String platform, long now) {
        if (context == null || platform == null || platform.isEmpty()) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long cashierAt = prefs.getLong(platform + ".cashier_at", 0L);
        return cashierAt > 0 && now >= cashierAt && now - cashierAt <= ZERO_AMOUNT_BANK_WINDOW_MS;
    }

    static synchronized void clearUnconfirmedDraft(Context context, String platform) {
        if (context == null || platform == null || platform.isEmpty()) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!prefs.getBoolean(platform + ".from_result", false)) {
            prefs.edit()
                    .remove(platform + ".seen")
                    .remove(platform + ".amount")
                    .remove(platform + ".cashier_at")
                    .apply();
        }
    }

    static synchronized ParsedPayment enrichBankPayment(Context context, ParsedPayment payment) {
        if (payment == null) return null;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!isBankSource(payment)) {
            String platform = platform(payment.sourcePackage);
            if (platform.isEmpty()) return payment;
            enrichWalletFromCachedContext(context, prefs, platform, payment);
            enrichFromEarlierBank(context, platform, payment);
            return payment;
        }

        String bankAccount = resolveBankAccount(context, payment);
        List<String> matched = new ArrayList<>();
        for (String platform : new String[]{"微信", "支付宝", "淘宝", "云闪付"}) {
            if (matchesBankToWalletContext(prefs, platform, payment, bankAccount)) {
                matched.add(platform);
            }
        }
        if (matched.size() == 1) {
            String selected = matched.get(0);
            mergeWalletIntoBank(prefs, selected, payment);
            // A cached purchase can enrich only one bank movement, never a second equal-sized debit.
            prefs.edit().remove(selected + ".seen").remove(selected + ".cashier_at").apply();
        } else if (matched.size() == 2 && matched.contains("淘宝") && matched.contains("支付宝")) {
            // 淘宝内嵌支付宝收银台下单时，淘宝与支付宝可能缓存同一笔同金额交易，并非多笔歧义
            long tbAmt = prefs.getLong("淘宝.amount", 0L);
            long aliAmt = prefs.getLong("支付宝.amount", 0L);
            if (tbAmt > 0 && tbAmt == aliAmt) {
                String selected = prefs.getBoolean("支付宝.from_result", false) ? "支付宝" : "淘宝";
                mergeWalletIntoBank(prefs, selected, payment);
                prefs.edit()
                        .remove("淘宝.seen").remove("淘宝.cashier_at")
                        .remove("支付宝.seen").remove("支付宝.cashier_at")
                        .apply();
            }
        }
        return payment;
    }

    private static void enrichWalletFromCachedContext(Context context, SharedPreferences prefs,
                                                      String platform, ParsedPayment payment) {
        long now = System.currentTimeMillis();
        long seen = prefs.getLong(platform + ".seen", 0L);
        long age = now - seen;
        if (seen <= 0 || age < 0 || age > MAX_AGE_MS) return;
        String cachedType = prefs.getString(platform + ".type", "");
        if (!RecentPaymentGate.isCompatibleCrossSourceType(payment.type, cachedType)) return;
        long cachedAmount = prefs.getLong(platform + ".amount", 0L);
        if (cachedAmount <= 0 || (payment.amountCents > 0 && cachedAmount != payment.amountCents)) return;
        if (payment.occurredAt > 0 && Math.abs(payment.occurredAt - seen) > MAX_AGE_MS) return;

        // 淘宝支付成功页本身未显示金额时，若 30 秒内刚经过支付收银台，自动继承收银台/确认订单实付金额
        if (payment.amountCents <= 0 && "淘宝".equals(platform) && age <= PREVIEW_WALLET_MAX_AGE_MS) {
            long cashierAt = prefs.getLong(platform + ".cashier_at", 0L);
            if (cashierAt > 0 && now - cashierAt >= 0 && now - cashierAt <= ZERO_AMOUNT_BANK_WINDOW_MS) {
                payment.amountCents = cachedAmount;
                String formatted = PaymentParser.formatMoney(cachedAmount);
                if (payment.rawText != null && !payment.rawText.contains(formatted)) {
                    payment.rawText = payment.rawText + " 实付¥" + formatted;
                }
                if (payment.notificationKey != null && payment.notificationKey.contains(":0:")) {
                    payment.notificationKey = payment.notificationKey.replace(":0:", ":" + cachedAmount + ":");
                }
            }
        }

        String cachedAccount = prefs.getString(platform + ".account", "");
        String cachedMerchant = prefs.getString(platform + ".merchant", "");
        boolean cachedFromResult = prefs.getBoolean(platform + ".from_result", false);
        boolean cachedExplicitWallet = prefs.getBoolean(platform + ".explicit_wallet", false);
        boolean cachedSwitched = prefs.getBoolean(platform + ".switched", false);

        if (SmartPurposePredictor.hasExplicitMerchant(payment.merchant, payment.sourceApp)
                && SmartPurposePredictor.hasExplicitMerchant(cachedMerchant, platform)
                && !TransactionStore.normalizeMerchantKey(payment.merchant, "")
                .equals(TransactionStore.normalizeMerchantKey(cachedMerchant, ""))) {
            return;
        }

        String ownAccount;
        try (TransactionStore store = new TransactionStore(context)) {
            ownAccount = store.inferAccount(payment.rawText, payment.sourceApp);
        }
        if (SmartPurposePredictor.hasExplicitMerchant(cachedMerchant, platform)
                && !SmartPurposePredictor.hasExplicitMerchant(payment.merchant, payment.sourceApp)) {
            payment.merchant = cachedMerchant;
        }

        if (!"未确认账户".equals(ownAccount)) {
            return;
        }

        if (ClassificationRules.isBankAccountName(cachedAccount)) {
            payment.inferredAccountHint = cachedAccount;
            payment.previewWalletAccount = null;
        } else if (RecentPaymentGate.isWalletAccountForPlatform(cachedAccount, platform)) {
            if (cachedFromResult && cachedExplicitWallet) {
                payment.inferredAccountHint = cachedAccount;
            } else if (!cachedSwitched && cachedExplicitWallet && age <= PREVIEW_WALLET_MAX_AGE_MS) {
                // 仅来自支付前确认页的零钱预览，不直接写入 rawText，交由延迟确认与银行实扣校正
                payment.previewWalletAccount = cachedAccount;
            }
        }
    }

    private static void enrichFromEarlierBank(Context context, String platform, ParsedPayment payment) {
        if (payment.amountCents <= 0) return;
        Transaction candidate = null;
        try (TransactionStore store = new TransactionStore(context)) {
            String ownAccount = store.inferAccount(payment.rawText, payment.sourceApp);
            // 明确收据已证明是钱包余额或已明确具体银行卡时，不再从历史银行记录猜账户
            if (ClassificationRules.isBankAccountName(ownAccount)) return;
            if (RecentPaymentGate.isWalletAccountForPlatform(ownAccount, platform)
                    && ClassificationRules.hasExplicitWalletProof(payment.rawText, ownAccount)) {
                return;
            }
            if (!safe(payment.inferredAccountHint).isEmpty()
                    && ClassificationRules.isBankAccountName(payment.inferredAccountHint)) {
                return;
            }
            boolean strictPlatformRequired = RecentPaymentGate.isWalletAccountForPlatform(ownAccount, platform)
                    || !safe(payment.previewWalletAccount).isEmpty();

            for (Transaction prior : store.recent(120)) {
                if (!RecentPaymentGate.isBankTransaction(prior.sourceApp, prior.accountName)
                        || prior.amountCents != payment.amountCents
                        || !RecentPaymentGate.isCompatibleCrossSourceType(prior.type, payment.type)
                        || Math.abs(prior.occurredAt - payment.occurredAt) > MAX_AGE_MS
                        || RecentPaymentGate.hasPlatformSource(context, prior.id, platform)) {
                    continue;
                }
                String bankRaw = safe(prior.rawText);
                if (RecentPaymentGate.bankIsOfflinePhysicalCard(bankRaw)) continue;
                if (RecentPaymentGate.bankMentionsOtherPlatform(bankRaw, platform)) continue;
                boolean explicitPlatform = RecentPaymentGate.bankMentionsPlatform(bankRaw, platform);
                boolean shortSameAmountFallback = !strictPlatformRequired
                        && Math.abs(prior.occurredAt - payment.occurredAt) <= SHORT_SAME_AMOUNT_BANK_WINDOW_MS
                        && !RecentPaymentGate.hasAnyWalletSource(context, prior.id);
                if (!explicitPlatform && !shortSameAmountFallback) continue;
                if (safe(prior.accountName).isEmpty() || "未确认账户".equals(prior.accountName)) continue;
                if (SmartPurposePredictor.hasExplicitMerchant(prior.merchant, prior.sourceApp)
                        && SmartPurposePredictor.hasExplicitMerchant(payment.merchant, payment.sourceApp)
                        && !TransactionStore.normalizeMerchantKey(prior.merchant, "").equals(
                                TransactionStore.normalizeMerchantKey(payment.merchant, ""))) {
                    continue;
                }
                if (candidate != null) return;
                candidate = prior;
            }
        }
        if (candidate != null) {
            payment.inferredAccountHint = candidate.accountName;
            payment.previewWalletAccount = null;
        }
    }

    private static boolean matchesBankToWalletContext(SharedPreferences prefs, String platform,
                                                      ParsedPayment payment, String bankAccount) {
        long now = System.currentTimeMillis();
        long seen = prefs.getLong(platform + ".seen", 0L);
        long age = now - seen;
        if (seen <= 0 || age < 0 || age > MAX_AGE_MS) return false;
        String cachedType = prefs.getString(platform + ".type", "");
        boolean zeroAmountGenericBank = payment.amountCents <= 0 && isGenericDirectionBankNotice(payment.rawText);
        boolean typeCompatible = zeroAmountGenericBank
                ? ("expense".equals(cachedType) || "refund".equals(cachedType))
                : RecentPaymentGate.isCompatibleCrossSourceType(payment.type, cachedType);
        if (!typeCompatible) return false;
        long amount = prefs.getLong(platform + ".amount", 0L);
        if (amount <= 0 || (payment.amountCents > 0 && amount != payment.amountCents)) return false;
        if (payment.occurredAt > 0 && Math.abs(payment.occurredAt - seen) > MAX_AGE_MS) return false;

        String raw = safe(payment.rawText);
        if (RecentPaymentGate.bankIsOfflinePhysicalCard(raw)) return false;
        if (RecentPaymentGate.bankMentionsOtherPlatform(raw, platform)) return false;

        String cachedAccount = prefs.getString(platform + ".account", "");
        String cachedMerchant = prefs.getString(platform + ".merchant", "");
        String cachedRaw = prefs.getString(platform + ".raw", "");
        boolean cachedFromResult = prefs.getBoolean(platform + ".from_result", false);
        boolean cachedExplicitWallet = prefs.getBoolean(platform + ".explicit_wallet", false);

        if (SmartPurposePredictor.hasExplicitMerchant(payment.merchant, payment.sourceApp)
                && SmartPurposePredictor.hasExplicitMerchant(cachedMerchant, platform)
                && !TransactionStore.normalizeMerchantKey(payment.merchant, "")
                .equals(TransactionStore.normalizeMerchantKey(cachedMerchant, ""))) {
            return false;
        }

        boolean explicitPlatform = RecentPaymentGate.bankMentionsPlatform(raw, platform);
        boolean sameBank = !bankAccount.isEmpty() && bankAccount.equals(cachedAccount);
        boolean otherBank = ClassificationRules.isBankAccountName(cachedAccount) && !sameBank;
        if (otherBank) return false;

        // 明确来自钱包收据的纯零钱/余额支付，绝不与银行卡扣款互串
        if (RecentPaymentGate.isWalletAccountForPlatform(cachedAccount, platform)
                && cachedFromResult && cachedExplicitWallet) {
            return false;
        }

        // 银行隐藏金额通知（如中国银行“您有1条消息 借记卡动账提醒”，无金额且无“微信/财付通”字样）：
        // 在 30 秒内可直接配对同一笔未标明付款方式的微信/支付宝已支付通知，借用其金额与方向！
        // 但若钱包缓存的是提现/转出/余额宝转入/零钱充值，则绝不能当成普通消费填充（交由内部转账逻辑处理）。
        if (payment.amountCents <= 0) {
            if (containsAny(cachedRaw, "提现", "转出成功", "成功转出", "转出到", "转出至",
                    "转出申请", "余额宝转出", "零钱转出", "转入余额宝", "余额宝转入", "零钱充值", "转入零钱")) {
                return false;
            }
            boolean resultScreen = cachedFromResult
                    || containsAny(cachedRaw, "支付成功", "付款成功", "消费成功", "交易成功", "交易完成",
                    "付款完成", "支付完成", "已支付", "银联交易详情", "退款到账", "已退款",
                    "确认收款", "待对方收款", "朋友收款", "转账成功", "已转账", "已发起转账", "转账已发起", "将退还给你");
            // 微信转账/发红包、淘宝内嵌支付宝收银台支付时，密码/指纹弹窗可能受系统 FLAG_SECURE 隔离，但前一步的
            // “转账金额/塞钱进红包/确认订单+进入收银台”始终可读；当真实银行 0 金额动账提醒在 25 秒内紧随到达时，银行动账本身即可证明付款已成交。
            long cashierAt = prefs.getLong(platform + ".cashier_at", 0L);
            boolean enteredCashier = cashierAt > 0 && now - cashierAt >= 0 && now - cashierAt <= ZERO_AMOUNT_BANK_WINDOW_MS;
            boolean freshConfirmSheet = !resultScreen && age <= 25_000L
                    && (sameBank || "未确认账户".equals(cachedAccount))
                    && (containsAny(cachedRaw, "支付密码", "请输入支付密码", "使用密码", "指纹", "面容",
                    "确认支付", "确认付款", "立即支付", "立即付款", "确认并付款", "支付宝付款", "免密支付",
                    "塞钱进红包", "转账金额", "转账给", "添加转账说明", "微信转账")
                    || (enteredCashier && containsAny(cachedRaw, "提交订单", "确认订单", "付款方式", "支付方式", "合计", "实付")));
            if (age > ZERO_AMOUNT_BANK_WINDOW_MS || (!resultScreen && !freshConfirmSheet)) return false;
            return sameBank || "未确认账户".equals(cachedAccount)
                    || (RecentPaymentGate.isWalletAccountForPlatform(cachedAccount, platform) && !cachedFromResult);
        }

        if (sameBank) {
            return true;
        }
        if ("未确认账户".equals(cachedAccount)) {
            return explicitPlatform
                    || (age <= SHORT_SAME_AMOUNT_BANK_WINDOW_MS && cachedFromResult);
        }
        // 仅在预览态猜成钱包余额、而银行端明确携带渠道或 30 秒内同金额实扣到达时，以银行实扣为准
        return RecentPaymentGate.isWalletAccountForPlatform(cachedAccount, platform)
                && !cachedFromResult
                && (explicitPlatform || age <= SHORT_SAME_AMOUNT_BANK_WINDOW_MS);
    }

    private static void mergeWalletIntoBank(SharedPreferences prefs, String platform, ParsedPayment payment) {
        if (payment.amountCents <= 0) {
            payment.amountCents = prefs.getLong(platform + ".amount", 0L);
            String cachedType = prefs.getString(platform + ".type", "");
            if (isGenericDirectionBankNotice(payment.rawText)
                    && ("expense".equals(cachedType) || "refund".equals(cachedType))) {
                payment.type = cachedType;
            }
        }
        String merchant = prefs.getString(platform + ".merchant", "");
        if (SmartPurposePredictor.hasExplicitMerchant(merchant, platform)
                && !SmartPurposePredictor.hasExplicitMerchant(payment.merchant, payment.sourceApp)) {
            payment.merchant = merchant;
        }
    }

    static boolean isGenericDirectionBankNotice(String raw) {
        String text = safe(raw).replace("借记卡", "");
        return !containsAny(text, "支出", "消费", "扣款", "付款", "转出", "取现", "借记",
                "入账", "到账", "收入", "转入", "收款", "贷记", "来账", "退款");
    }

    private static String resolveBankAccount(Context context, ParsedPayment payment) {
        try (TransactionStore store = new TransactionStore(context)) {
            String inferred = store.inferAccount(payment.rawText, payment.sourceApp);
            if (!"未确认账户".equals(inferred)) return inferred;
        } catch (RuntimeException ignored) {
        }
        return safe(payment.sourceApp);
    }

    static boolean isBankSource(ParsedPayment payment) {
        if (payment == null) return false;
        String source = safe(payment.sourceApp);
        if (RecentPaymentGate.isWalletPlatform(source) || "长安通互联互通卡".equals(source) || "京东金融".equals(source)) {
            return false;
        }
        return source.endsWith("银行")
                || containsAny(source, "银行动账")
                || (PaymentParser.isSmsPackage(payment.sourcePackage)
                    && (source.equals(payment.sourcePackage) || ClassificationRules.isBankAccountName(source)));
    }

    static boolean looksLikeWechatBankPayment(String raw) {
        return containsAny(safe(raw), "财付通", "微信");
    }

    // Card payments are now stored immediately when their account is known.
    static boolean shouldDeferWechatCardPaymentToBank(ParsedPayment payment) { return false; }

    static boolean isExplicitWechatWalletPayment(ParsedPayment payment) {
        return payment != null && "微信".equals(payment.sourceApp)
                && ClassificationRules.hasExplicitWalletProof(payment.rawText, "微信零钱");
    }

    static synchronized boolean hasRecentWechatWalletPaymentContext(Context context, ParsedPayment payment) {
        if (payment == null) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long seen = prefs.getLong("微信.seen", 0L);
        long age = System.currentTimeMillis() - seen;
        return seen > 0 && age >= 0 && age <= MAX_AGE_MS
                && "微信零钱".equals(prefs.getString("微信.account", ""))
                && prefs.getBoolean("微信.explicit_wallet", false);
    }

    private static String platform(String pkg) {
        if ("com.tencent.mm".equals(pkg)) return "微信";
        if ("com.eg.android.AlipayGphone".equals(pkg)) return "支付宝";
        if ("com.taobao.taobao".equals(pkg)) return "淘宝";
        if ("com.unionpay".equals(pkg)) return "云闪付";
        return "";
    }

    private static boolean containsAny(String raw, String... words) {
        for (String word : words) if (raw.contains(word)) return true;
        return false;
    }

    private static String safe(String value) { return value == null ? "" : value; }
}
