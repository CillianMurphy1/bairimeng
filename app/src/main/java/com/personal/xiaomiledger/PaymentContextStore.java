package com.personal.xiaomiledger;

import android.content.Context;
import android.content.SharedPreferences;

/** Independent wallet contexts, always timestamped with wall clock at observation time. */
final class PaymentContextStore {
    private static final String PREFS = "payment_context_v2";
    private static final long MAX_AGE_MS = 90000L;

    private PaymentContextStore() {}

    static void rememberIfUseful(Context context, String packageName, String rawText, long occurredAt) {
        String platform = platform(packageName);
        if (platform.isEmpty() || rawText == null || rawText.isEmpty()) return;
        String raw = rawText.replaceAll("\\s+", " ").trim();
        if (!containsAny(raw, "支付", "付款", "收款", "到账", "退款", "红包")) return;
        long now = System.currentTimeMillis();
        ParsedPayment parsed = PaymentParser.parseRawText(packageName, raw, now);
        if (parsed == null || parsed.amountCents <= 0) return;
        String account;
        try (TransactionStore store = new TransactionStore(context)) {
            account = store.inferAccount(raw, platform);
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong(platform + ".seen", now)
                .putLong(platform + ".amount", parsed.amountCents)
                .putString(platform + ".account", account)
                .putString(platform + ".merchant", safe(parsed.merchant))
                .putString(platform + ".type", safe(parsed.type))
                .putString(platform + ".raw", raw)
                .apply();
    }

    static ParsedPayment enrichBankPayment(Context context, ParsedPayment payment) {
        if (payment == null) return null;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!isBankSource(payment)) {
            String platform = platform(payment.sourcePackage);
            if (platform.isEmpty()) return payment;
            if (matches(prefs, platform, payment, false)) merge(prefs, platform, payment);
            enrichFromEarlierBank(context, platform, payment);
            return payment;
        }
        String selected = "";
        for (String platform : new String[]{"微信", "支付宝"}) {
            if (!matches(prefs, platform, payment, true)) continue;
            if (!selected.isEmpty()) return payment; // Ambiguous same-amount contexts: keep bank evidence intact.
            selected = platform;
        }
        if (!selected.isEmpty()) {
            merge(prefs, selected, payment);
            // A cached purchase can enrich only one bank movement, never a second equal-sized debit.
            prefs.edit().remove(selected + ".seen").apply();
        }
        return payment;
    }

    private static void enrichFromEarlierBank(Context context, String platform, ParsedPayment payment) {
        if (payment.amountCents <= 0 || !"未确认账户".equals(
                ClassificationRules.inferAccount(payment.rawText, payment.sourceApp))) return;
        Transaction candidate = null;
        try (TransactionStore store = new TransactionStore(context)) {
            for (Transaction prior : store.recent(120)) {
                if (!safe(prior.sourceApp).endsWith("银行") || prior.amountCents != payment.amountCents
                        || !safe(prior.type).equals(payment.type)
                        || Math.abs(prior.occurredAt - payment.occurredAt) > MAX_AGE_MS
                        || RecentPaymentGate.hasSource(context, prior.id, payment)) continue;
                String bankRaw = safe(prior.rawText);
                boolean providerMatches = "微信".equals(platform) ? containsAny(bankRaw, "微信", "财付通")
                        : containsAny(bankRaw, "支付宝", "蚂蚁");
                if (!providerMatches || safe(prior.accountName).isEmpty()) continue;
                if (SmartPurposePredictor.hasExplicitMerchant(prior.merchant, prior.sourceApp)
                        && SmartPurposePredictor.hasExplicitMerchant(payment.merchant, payment.sourceApp)
                        && !TransactionStore.normalizeMerchantKey(prior.merchant, "").equals(
                                TransactionStore.normalizeMerchantKey(payment.merchant, ""))) continue;
                if (candidate != null) return;
                candidate = prior;
            }
        }
        if (candidate != null) payment.rawText = safe(payment.rawText) + " " + candidate.accountName + " " + safe(candidate.rawText);
    }

    private static boolean matches(SharedPreferences prefs, String platform, ParsedPayment payment, boolean bank) {
        long now = System.currentTimeMillis();
        long age = now - prefs.getLong(platform + ".seen", 0);
        if (age < 0 || age > MAX_AGE_MS) return false;
        if (!safe(payment.type).equals(prefs.getString(platform + ".type", ""))) return false;
        long amount = prefs.getLong(platform + ".amount", 0);
        if (amount <= 0 || (payment.amountCents > 0 && amount != payment.amountCents)) return false;
        if (payment.occurredAt > 0 && Math.abs(payment.occurredAt - (now - age)) > MAX_AGE_MS) return false;
        String account = prefs.getString(platform + ".account", "");
        String raw = safe(payment.rawText);
        String cachedMerchant = prefs.getString(platform + ".merchant", "");
        if (bank) {
            if (!account.equals(payment.sourceApp)) return false;
            if (payment.amountCents <= 0) {
                String cached = prefs.getString(platform + ".raw", "");
                boolean provider = "微信".equals(platform) ? containsAny(raw, "微信", "财付通")
                        : containsAny(raw, "支付宝", "蚂蚁");
                if (!provider || age > 10000L || !containsAny(cached, "支付成功", "付款成功", "交易成功")) return false;
            }
            if ("微信".equals(platform) && containsAny(raw, "支付宝", "蚂蚁")) return false;
            if ("支付宝".equals(platform) && containsAny(raw, "微信", "财付通")) return false;
            return true;
        }
        String known = ClassificationRules.inferAccount(raw, payment.sourceApp);
        if (!"未确认账户".equals(known) && !known.equals(account)) return false;
        // Do not borrow context from a different merchant or a generic bank-card attempt.
        if (SmartPurposePredictor.hasExplicitMerchant(payment.merchant, payment.sourceApp)
                && !cachedMerchant.isEmpty() && !cachedMerchant.equals(payment.merchant)) return false;
        return containsAny(raw, "支付成功", "付款成功", "交易成功", "到账", "退款")
                && (!cachedMerchant.isEmpty() && cachedMerchant.equals(payment.merchant)
                    || prefs.getString(platform + ".raw", "").equals(raw));
    }

    private static void merge(SharedPreferences prefs, String platform, ParsedPayment payment) {
        if (payment.amountCents <= 0) payment.amountCents = prefs.getLong(platform + ".amount", 0);
        String merchant = prefs.getString(platform + ".merchant", "");
        if (!merchant.isEmpty() && !SmartPurposePredictor.hasExplicitMerchant(payment.merchant, payment.sourceApp)) {
            payment.merchant = merchant;
        }
        String raw = prefs.getString(platform + ".raw", "");
        if (!raw.isEmpty() && !safe(payment.rawText).contains(raw)) payment.rawText = safe(payment.rawText) + " " + raw;
    }

    static boolean isBankSource(ParsedPayment payment) {
        String source = payment == null ? "" : safe(payment.sourceApp);
        return source.endsWith("银行") || containsAny(source, "银行动账");
    }

    static boolean looksLikeWechatBankPayment(String raw) {
        return containsAny(safe(raw), "财付通", "微信");
    }

    // Card payments are now stored immediately when their account is known.
    static boolean shouldDeferWechatCardPaymentToBank(ParsedPayment payment) { return false; }

    static boolean isExplicitWechatWalletPayment(ParsedPayment payment) {
        return payment != null && "微信".equals(payment.sourceApp)
                && "微信零钱".equals(ClassificationRules.inferAccount(payment.rawText, payment.sourceApp));
    }

    static boolean hasRecentWechatWalletPaymentContext(Context context, ParsedPayment payment) {
        if (payment == null) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return matches(prefs, "微信", payment, false)
                && "微信零钱".equals(prefs.getString("微信.account", ""));
    }

    private static String platform(String pkg) {
        if ("com.tencent.mm".equals(pkg)) return "微信";
        if ("com.eg.android.AlipayGphone".equals(pkg)) return "支付宝";
        return "";
    }

    private static boolean containsAny(String raw, String... words) {
        for (String word : words) if (raw.contains(word)) return true;
        return false;
    }

    private static String safe(String value) { return value == null ? "" : value; }
}
