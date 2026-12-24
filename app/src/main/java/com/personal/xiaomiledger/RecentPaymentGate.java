package com.personal.xiaomiledger;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Dedupe delivery identities, 4-channel cross-source fusion, and pending wallet reminder coordination. */
final class RecentPaymentGate {
    private static final String PREFS = "recent_payment_gate_v2";
    private static final String KEY_HANDLED_ORDERED = "keys_ordered";
    private static final String KEY_SOURCES_ORDERED = "sources_ordered";
    private static final String KEY_REMINDED_ORDERED = "reminded_ordered";
    private static final String KEY_TENTATIVE_WALLETS = "tentative_wallets";
    private static final String KEY_PENDING_REMINDERS = "pending_wallet_reminders";
    private static final String KEY_PENDING_ZERO_BANKS = "pending_zero_banks";
    private static final int MAX_KEYS = 240;
    private static final int MAX_REMINDERS = 60;
    static final long CROSS_SOURCE_FUSION_WINDOW_MS = 180000L;
    static final long BANK_APP_SMS_FUSION_WINDOW_MS = 120000L;
    static final long SAME_APP_CAPTURE_WINDOW_MS = 15000L;
    static final long SHORT_SAME_AMOUNT_BANK_WINDOW_MS = 30000L;
    static final long ZERO_AMOUNT_BANK_PAIR_WINDOW_MS = 30000L;
    static final long LATE_ZERO_AMOUNT_BANK_MIGRATE_WINDOW_MS = 60000L;
    static final long WALLET_DEFER_MS = 5000L;
    static final long ZERO_AMOUNT_BANK_DEFER_MS = 5000L;
    private static final long REMINDER_RETENTION_MS = 300000L;
    private static final Pattern ORDER_REF_PATTERN = Pattern.compile("(?:交易单号|订单号|商户单号)[:：\\s]*([a-zA-Z0-9-]{4,})");

    static final class FusionMatch {
        final Transaction prior;
        final boolean migrateAccountToIncoming;
        final boolean upgradeIncomeToRefund;

        FusionMatch(Transaction prior, boolean migrateAccountToIncoming, boolean upgradeIncomeToRefund) {
            this.prior = prior;
            this.migrateAccountToIncoming = migrateAccountToIncoming;
            this.upgradeIncomeToRefund = upgradeIncomeToRefund;
        }
    }

    static final class PendingReminder {
        String key;
        String platform;
        String type;
        long amountCents;
        long occurredAt;
        long createdAt;
        String merchant;
        String capture; // "access" or "notify"
        boolean shown;
        boolean consumed;
    }

    static final class PendingZeroBank {
        String key;
        String bankAccount;
        String bankChannel;
        String type;
        String rawText;
        long occurredAt;
        long createdAt;
        boolean shown;
        boolean consumed;
    }

    private RecentPaymentGate() {}

    static synchronized boolean shouldSkipAndRemember(Context context, ParsedPayment payment) {
        if (payment == null || safe(payment.notificationKey).isEmpty()) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> keys = readOrderedSet(prefs, KEY_HANDLED_ORDERED, "keys");
        if (!keys.add(payment.notificationKey)) return true;
        SharedPreferences.Editor editor = prefs.edit();
        while (keys.size() > MAX_KEYS) {
            String expired = keys.iterator().next();
            keys.remove(expired);
            editor.remove("tx:" + expired);
        }
        editor.putString(KEY_HANDLED_ORDERED, encodeOrderedSet(keys)).remove("keys").apply();
        return false;
    }

    static synchronized boolean wasHandled(Context context, ParsedPayment payment) {
        if (payment == null || safe(payment.notificationKey).isEmpty()) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return readOrderedSet(prefs, KEY_HANDLED_ORDERED, "keys").contains(payment.notificationKey);
    }

    static synchronized boolean wasReminded(Context context, ParsedPayment payment) {
        if (payment == null || safe(payment.notificationKey).isEmpty()) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return readOrderedSet(prefs, KEY_REMINDED_ORDERED, null).contains(payment.notificationKey);
    }

    static synchronized void markReminded(Context context, ParsedPayment payment) {
        if (payment == null || safe(payment.notificationKey).isEmpty()) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> keys = readOrderedSet(prefs, KEY_REMINDED_ORDERED, null);
        if (!keys.add(payment.notificationKey)) return;
        trim(keys);
        prefs.edit().putString(KEY_REMINDED_ORDERED, encodeOrderedSet(keys)).apply();
    }

    static synchronized void rememberTransactionSource(Context context, long id, ParsedPayment payment) {
        rememberTransactionSource(context, id, payment, "");
    }

    static synchronized void rememberTransactionSource(Context context, long id, ParsedPayment payment, String resolvedAccount) {
        if (payment == null || id <= 0) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> sources = readOrderedSet(prefs, KEY_SOURCES_ORDERED, "sources");
        sources.add(id + "|" + channel(payment, resolvedAccount));
        trim(sources);
        SharedPreferences.Editor editor = prefs.edit()
                .putString(KEY_SOURCES_ORDERED, encodeOrderedSet(sources))
                .remove("sources");
        if (!safe(payment.notificationKey).isEmpty()) {
            editor.putLong("tx:" + payment.notificationKey, id);
        }
        editor.apply();
    }

    static synchronized void rememberRawChannel(Context context, long id, String channelKey) {
        if (id <= 0 || safe(channelKey).isEmpty()) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> sources = readOrderedSet(prefs, KEY_SOURCES_ORDERED, "sources");
        sources.add(id + "|" + channelKey);
        trim(sources);
        prefs.edit().putString(KEY_SOURCES_ORDERED, encodeOrderedSet(sources)).remove("sources").apply();
    }

    static synchronized void markTentativeWallet(Context context, long txId) {
        if (txId <= 0) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> set = readOrderedSet(prefs, KEY_TENTATIVE_WALLETS, null);
        set.add(String.valueOf(txId));
        while (set.size() > 120) set.remove(set.iterator().next());
        prefs.edit().putString(KEY_TENTATIVE_WALLETS, encodeOrderedSet(set)).apply();
    }

    static synchronized void clearTentativeWallet(Context context, long txId) {
        if (txId <= 0) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> set = readOrderedSet(prefs, KEY_TENTATIVE_WALLETS, null);
        if (set.remove(String.valueOf(txId))) {
            prefs.edit().putString(KEY_TENTATIVE_WALLETS, encodeOrderedSet(set)).apply();
        }
    }

    static synchronized boolean isTentativeWallet(Context context, long txId) {
        if (txId <= 0) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return readOrderedSet(prefs, KEY_TENTATIVE_WALLETS, null).contains(String.valueOf(txId));
    }

    static Transaction findFusionCandidate(Context context, TransactionStore store, Transaction incoming, ParsedPayment payment) {
        FusionMatch match = findFusionMatch(context, store, incoming, payment);
        return match != null ? match.prior : null;
    }

    static synchronized FusionMatch findFusionMatch(Context context, TransactionStore store,
                                                    Transaction incoming, ParsedPayment payment) {
        if (incoming == null || payment == null || incoming.amountCents <= 0) return null;
        if ("transfer".equals(incoming.type) || "adjustment".equals(incoming.type)) return null;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> sources = readOrderedSet(prefs, KEY_SOURCES_ORDERED, "sources");
        LinkedHashSet<String> tentativeWallets = readOrderedSet(prefs, KEY_TENTATIVE_WALLETS, null);
        String incomingChannel = channel(payment, incoming.accountName);
        List<Transaction> recent = store.recent(120);
        for (Transaction prior : recent) {
            if ("transfer".equals(prior.type) || "adjustment".equals(prior.type)) continue;
            if (prior.amountCents != incoming.amountCents) continue;
            if (sources.contains(prior.id + "|" + incomingChannel)) continue;
            boolean priorTentative = tentativeWallets.contains(String.valueOf(prior.id));
            FusionMatch decision = evaluateFusionCandidate(prior, incoming, payment, sources, priorTentative);
            if (decision != null) {
                return decision;
            }
        }
        return null;
    }

    /**
     * 当钱包通知/无障碍本身未携带扣款账户（account == "未确认账户"）时，
     * 检查是否已有同金额的同钱包另一采集源（access <-> notify）或已入账银行卡账单可直接融合，
     * 避免弹出多余的“微信待确认”通知。
     */
    static synchronized FusionMatch findUnconfirmedWalletFusionMatch(Context context, TransactionStore store,
                                                                     ParsedPayment payment) {
        if (payment == null || payment.amountCents <= 0 || !isWalletSource(payment)) return null;
        String platform = walletPlatformOf(payment);
        if (platform.isEmpty()) return null;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> sources = readOrderedSet(prefs, KEY_SOURCES_ORDERED, "sources");
        String incomingChannel = channel(payment, "");
        long occurredAt = payment.occurredAt > 0 ? payment.occurredAt : System.currentTimeMillis();
        List<Transaction> recent = store.recent(120);

        for (Transaction prior : recent) {
            if ("transfer".equals(prior.type) || "adjustment".equals(prior.type)) continue;
            if (prior.amountCents != payment.amountCents) continue;
            if (sources.contains(prior.id + "|" + incomingChannel)) continue;

            // 订单号或明确商户冲突时绝不合并
            if (hasConflictingOrderOrMerchant(prior.rawText, prior.merchant, prior.sourceApp,
                    payment.rawText, payment.merchant, payment.sourceApp)) {
                continue;
            }

            long gap = Math.abs(prior.occurredAt - occurredAt);
            // 1. 同钱包相反采集源（如无障碍已建单，通知后到但无付款方式），或淘宝与内嵌支付宝双源同单融合
            boolean samePlatform = isCompatibleWalletPair(prior.sourceApp, platform)
                    || hasPlatformSourceInSet(sources, prior.id, platform);
            boolean oppositeCapture = safe(prior.notificationKey).startsWith("access:")
                    != safe(payment.notificationKey).startsWith("access:");
            boolean crossAppPair = !safe(prior.sourceApp).equals(platform);
            if (samePlatform && (oppositeCapture || crossAppPair) && safe(prior.type).equals(safe(payment.type))
                    && gap <= SAME_APP_CAPTURE_WINDOW_MS) {
                return new FusionMatch(prior, false, false);
            }

            // 2. 银行卡已先入账（无论是否含财付通字样），钱包后到且未标明账户
            if (isBankTransaction(prior.sourceApp, prior.accountName)
                    && isCompatibleCrossSourceType(prior.type, payment.type)
                    && gap <= CROSS_SOURCE_FUSION_WINDOW_MS
                    && !hasPlatformSourceInSet(sources, prior.id, platform)) {
                String bankRaw = safe(prior.rawText);
                if (bankIsOfflinePhysicalCard(bankRaw)) continue;
                if (bankMentionsOtherPlatform(bankRaw, platform)) continue;
                boolean explicitPlatform = bankMentionsPlatform(bankRaw, platform);
                boolean shortSameAmount = gap <= SHORT_SAME_AMOUNT_BANK_WINDOW_MS
                        && !hasAnyWalletSourceInSet(sources, prior.id);
                if (explicitPlatform || shortSameAmount) {
                    boolean upgradeRefund = "income".equals(prior.type) && "refund".equals(payment.type);
                    return new FusionMatch(prior, false, upgradeRefund);
                }
            }
        }
        return null;
    }

    /**
     * 纯规则判定函数（便于回归单元测试直接验证所有跨源融合与自愈场景）。
     */
    static FusionMatch evaluateFusionCandidate(Transaction prior, Transaction incoming, ParsedPayment payment,
                                               Set<String> sources, boolean priorTentativeWallet) {
        if (prior == null || incoming == null || payment == null) return null;
        if (prior.amountCents != incoming.amountCents || incoming.amountCents <= 0) return null;
        if (hasConflictingOrderOrMerchant(prior.rawText, prior.merchant, prior.sourceApp,
                incoming.rawText, incoming.merchant, incoming.sourceApp)) {
            return null;
        }

        long gap = Math.abs(prior.occurredAt - incoming.occurredAt);
        boolean oldIsWallet = isWalletPlatform(prior.sourceApp);
        boolean newIsWallet = isWalletSource(payment);
        boolean oldIsBank = isBankTransaction(prior.sourceApp, prior.accountName);
        boolean newIsBank = PaymentContextStore.isBankSource(payment)
                || (!newIsWallet && ClassificationRules.isBankAccountName(incoming.accountName));

        // 场景 A：钱包（微信/支付宝） <-> 银行卡跨源融合
        if ((oldIsWallet && newIsBank) || (oldIsBank && newIsWallet)) {
            if (gap > CROSS_SOURCE_FUSION_WINDOW_MS) return null;
            if (!isCompatibleCrossSourceType(prior.type, incoming.type)) return null;

            String walletSource = oldIsWallet ? safe(prior.sourceApp) : walletPlatformOf(payment);
            String walletRaw = oldIsWallet ? safe(prior.rawText) : safe(incoming.rawText);
            String walletAccount = oldIsWallet ? safe(prior.accountName) : safe(incoming.accountName);
            String bankRaw = oldIsBank ? safe(prior.rawText) : safe(incoming.rawText);
            String bankAccount = oldIsBank ? safe(prior.accountName) : safe(incoming.accountName);
            if (walletSource.isEmpty() || bankAccount.isEmpty() || "未确认账户".equals(bankAccount)) return null;
            if (bankIsOfflinePhysicalCard(bankRaw)) return null;
            if (bankMentionsOtherPlatform(bankRaw, walletSource)) return null;

            // 防止同一笔银行卡账单融合不同钱包平台，或同一笔钱包账单融合另一家银行卡
            if (oldIsBank && hasOtherWalletPlatformInSet(sources, prior.id, walletSource)) return null;
            if (oldIsWallet && hasOtherBankSourceInSet(sources, prior.id, bankAccount)) return null;

            boolean upgradeRefund = "income".equals(prior.type) && "refund".equals(incoming.type);
            boolean bankExplicitPlatform = bankMentionsPlatform(bankRaw, walletSource);

            // A1：双方已经指向同一张银行卡（无论是原文直接写银行全称/简称，还是支付前确认页识别到的同一银行卡）
            if (safe(prior.accountName).equals(incoming.accountName)) {
                return new FusionMatch(prior, false, upgradeRefund);
            }

            // A2：自愈校正 —— 微信先以试探态/默认零钱落库，银行随后带着明确“财付通/微信”或 30 秒内同金额非刷卡实扣到达
            boolean bankPlatformLinked = bankExplicitPlatform || gap <= SHORT_SAME_AMOUNT_BANK_WINDOW_MS;
            if (oldIsWallet && newIsBank
                    && isWalletAccountForPlatform(walletAccount, walletSource)
                    && bankPlatformLinked
                    && !hasAnyBankSourceInSet(sources, prior.id)) {
                boolean explicitProof = ClassificationRules.hasExplicitWalletProof(walletRaw, walletAccount);
                if (!explicitProof && (priorTentativeWallet || bankExplicitPlatform || gap <= SHORT_SAME_AMOUNT_BANK_WINDOW_MS)) {
                    return new FusionMatch(prior, true, upgradeRefund);
                }
                return null;
            }

            // A3：反向防双扣 —— 银行先入账，钱包随后以非明确余额证据到达
            if (oldIsBank && newIsWallet
                    && isWalletAccountForPlatform(walletAccount, walletSource)
                    && bankPlatformLinked) {
                boolean incomingExplicitProof = ClassificationRules.hasExplicitWalletProof(walletRaw, walletAccount);
                if (!incomingExplicitProof) {
                    return new FusionMatch(prior, false, upgradeRefund);
                }
                return null;
            }
            return null;
        }

        // 场景 B：同一钱包的双通道（无障碍页面 access: <-> 系统通知 notify:），或淘宝 <-> 支付宝/微信/云闪付同笔融合
        String incomingWalletPlatform = walletPlatformOf(payment);
        if (oldIsWallet && newIsWallet && isCompatibleWalletPair(prior.sourceApp, incomingWalletPlatform)) {
            boolean oppositeCapture = safe(prior.notificationKey).startsWith("access:")
                    != safe(payment.notificationKey).startsWith("access:");
            boolean crossAppPair = !safe(prior.sourceApp).equals(incomingWalletPlatform);
            if ((!oppositeCapture && !crossAppPair) || gap > SAME_APP_CAPTURE_WINDOW_MS) return null;
            if (!safe(prior.type).equals(safe(incoming.type))) return null;
            if (safe(prior.accountName).equals(incoming.accountName)) {
                return new FusionMatch(prior, false, false);
            }
            // 同钱包无障碍/通知若一方是试探零钱、另一方是明确银行卡，优先校正为银行卡
            String priorPlatform = safe(prior.sourceApp);
            if ((isWalletAccountForPlatform(prior.accountName, priorPlatform)
                    || isWalletAccountForPlatform(prior.accountName, incomingWalletPlatform))
                    && ClassificationRules.isBankAccountName(incoming.accountName)
                    && (priorTentativeWallet || !ClassificationRules.hasExplicitWalletProof(prior.rawText, prior.accountName))) {
                return new FusionMatch(prior, true, false);
            }
            if (ClassificationRules.isBankAccountName(prior.accountName)
                    && (isWalletAccountForPlatform(incoming.accountName, incomingWalletPlatform)
                    || isWalletAccountForPlatform(incoming.accountName, priorPlatform))
                    && (!safe(payment.previewWalletAccount).isEmpty()
                        || !ClassificationRules.hasExplicitWalletProof(incoming.rawText, incoming.accountName))) {
                return new FusionMatch(prior, false, false);
            }
            return null;
        }

        // 场景 C：同一银行卡的“银行 App 推送”与“银行短信”去重融合（不同通道 bank_app <-> bank_sms）
        if (oldIsBank && newIsBank
                && safe(prior.type).equals(safe(incoming.type))
                && safe(prior.accountName).equals(incoming.accountName)
                && gap <= BANK_APP_SMS_FUSION_WINDOW_MS) {
            boolean incomingSms = PaymentParser.isSmsPackage(payment.sourcePackage);
            boolean priorSms = isSmsNotificationKey(prior.notificationKey);
            if (incomingSms != priorSms) {
                return new FusionMatch(prior, false, false);
            }
        }

        return null;
    }

    /**
     * 登记延迟待确认钱包提醒；若同钱包相反采集源 15 秒内已登记同笔金额，则复用前者避免双弹。
     * @return true 表示应由当前调用方启动延迟定时检查；false 表示已存在主提醒，无需重复弹窗。
     */
    static synchronized boolean registerPendingWalletReminder(Context context, ParsedPayment payment) {
        if (payment == null || safe(payment.notificationKey).isEmpty() || !isWalletSource(payment)) return false;
        String platform = walletPlatformOf(payment);
        if (platform.isEmpty()) return false;
        long now = System.currentTimeMillis();
        long occurredAt = payment.occurredAt > 0 ? payment.occurredAt : now;
        String capture = safe(payment.notificationKey).startsWith("access:") ? "access" : "notify";

        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        List<PendingReminder> list = pruneReminders(readReminders(prefs), now);
        for (PendingReminder item : list) {
            if (item.key.equals(payment.notificationKey)) {
                if (!item.consumed
                        && SmartPurposePredictor.hasExplicitMerchant(payment.merchant, platform)
                        && (!SmartPurposePredictor.hasExplicitMerchant(item.merchant, platform)
                            || payment.merchant.trim().length() > item.merchant.length())) {
                    item.merchant = payment.merchant.trim();
                    writeReminders(prefs, list);
                }
                return false;
            }
        }

        boolean mergedIntoExisting = false;
        for (PendingReminder item : list) {
            if (item.consumed || !platform.equals(item.platform)
                    || item.amountCents != payment.amountCents
                    || !safe(item.type).equals(safe(payment.type))
                    || Math.abs(item.occurredAt - occurredAt) > SAME_APP_CAPTURE_WINDOW_MS) {
                continue;
            }
            if (!capture.equals(item.capture)) {
                if (SmartPurposePredictor.hasExplicitMerchant(payment.merchant, platform)
                        && !SmartPurposePredictor.hasExplicitMerchant(item.merchant, platform)) {
                    item.merchant = payment.merchant.trim();
                }
                mergedIntoExisting = true;
                break;
            }
        }

        PendingReminder entry = new PendingReminder();
        entry.key = payment.notificationKey;
        entry.platform = platform;
        entry.type = safe(payment.type);
        entry.amountCents = payment.amountCents;
        entry.occurredAt = occurredAt;
        entry.createdAt = now;
        entry.merchant = safe(payment.merchant).trim();
        entry.capture = capture;
        entry.shown = false;
        entry.consumed = mergedIntoExisting;
        list.add(entry);
        writeReminders(prefs, list);
        return !mergedIntoExisting;
    }

    static synchronized boolean isPendingWalletReminderConsumed(Context context, String notificationKey) {
        if (safe(notificationKey).isEmpty()) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        for (PendingReminder item : readReminders(prefs)) {
            if (notificationKey.equals(item.key)) {
                return item.consumed;
            }
        }
        return false;
    }

    static synchronized String getPendingWalletReminderMerchant(Context context, String notificationKey) {
        if (safe(notificationKey).isEmpty()) return "";
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        for (PendingReminder item : readReminders(prefs)) {
            if (notificationKey.equals(item.key)) {
                return safe(item.merchant);
            }
        }
        return "";
    }

    static synchronized void markPendingWalletReminderShown(Context context, String notificationKey) {
        if (safe(notificationKey).isEmpty()) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        List<PendingReminder> list = pruneReminders(readReminders(prefs), System.currentTimeMillis());
        boolean changed = false;
        for (PendingReminder item : list) {
            if (notificationKey.equals(item.key)) {
                item.shown = true;
                changed = true;
            }
        }
        if (changed) writeReminders(prefs, list);
    }

    static synchronized void markPendingWalletReminderConsumed(Context context, String notificationKey) {
        if (safe(notificationKey).isEmpty()) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        List<PendingReminder> list = pruneReminders(readReminders(prefs), System.currentTimeMillis());
        boolean changed = false;
        for (PendingReminder item : list) {
            if (notificationKey.equals(item.key) && !item.consumed) {
                item.consumed = true;
                changed = true;
            }
        }
        if (changed) writeReminders(prefs, list);
    }

    /**
     * 银行账单落库前偷看是否有可匹配的待确认钱包提醒，提前借用其明确商户名（实现银行入账即高置信自动归类）。
     */
    static synchronized String peekMatchingPendingWalletMerchant(Context context, ParsedPayment bankPayment) {
        if (bankPayment == null || bankPayment.amountCents <= 0) return "";
        long now = System.currentTimeMillis();
        long occurredAt = bankPayment.occurredAt > 0 ? bankPayment.occurredAt : now;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String bestMerchant = "";
        for (PendingReminder item : pruneReminders(readReminders(prefs), now)) {
            if (item.consumed || item.amountCents != bankPayment.amountCents) continue;
            if (!isCompatibleCrossSourceType(bankPayment.type, item.type)) continue;
            long gap = Math.abs(item.occurredAt - occurredAt);
            if (gap > CROSS_SOURCE_FUSION_WINDOW_MS) continue;
            if (!bankMatchesWalletReminder(bankPayment, item, gap)) continue;
            if (SmartPurposePredictor.hasExplicitMerchant(item.merchant, item.platform)
                    && item.merchant.length() > bestMerchant.length()) {
                bestMerchant = item.merchant;
            }
        }
        return bestMerchant;
    }

    /**
     * 银行卡账单成功入账或融合后，自动核销同笔钱包延迟/待确认提醒并立刻撤销状态栏里的旧“微信待确认”通知。
     */
    static synchronized String consumeMatchingPendingWalletReminders(Context context, Transaction savedBankTx,
                                                                     ParsedPayment bankPayment) {
        if (savedBankTx == null || bankPayment == null || savedBankTx.amountCents <= 0) return "";
        long now = System.currentTimeMillis();
        long occurredAt = savedBankTx.occurredAt > 0 ? savedBankTx.occurredAt : now;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        List<PendingReminder> list = pruneReminders(readReminders(prefs), now);
        LinkedHashSet<String> sources = readOrderedSet(prefs, KEY_SOURCES_ORDERED, "sources");
        boolean changed = false;
        boolean sourcesChanged = false;
        String bestMerchant = "";

        for (PendingReminder item : list) {
            if (item.consumed || item.amountCents != savedBankTx.amountCents) continue;
            if (!isCompatibleCrossSourceType(savedBankTx.type, item.type)) continue;
            long gap = Math.abs(item.occurredAt - occurredAt);
            if (gap > CROSS_SOURCE_FUSION_WINDOW_MS) continue;
            if (!bankMatchesWalletReminder(bankPayment, item, gap)) continue;

            item.consumed = true;
            changed = true;
            NotificationHelper.cancelPending(context, item.key);
            if (savedBankTx.id > 0) {
                sources.add(savedBankTx.id + "|" + item.platform + ":" + item.capture);
                sourcesChanged = true;
            }
            if (SmartPurposePredictor.hasExplicitMerchant(item.merchant, item.platform)
                    && item.merchant.length() > bestMerchant.length()) {
                bestMerchant = item.merchant;
            }
        }

        if (changed) {
            writeReminders(prefs, list);
        }
        if (sourcesChanged) {
            trim(sources);
            prefs.edit().putString(KEY_SOURCES_ORDERED, encodeOrderedSet(sources)).apply();
        }
        return bestMerchant;
    }

    private static boolean bankMatchesWalletReminder(ParsedPayment bankPayment, PendingReminder item, long gap) {
        String bankRaw = safe(bankPayment.rawText);
        if (bankIsOfflinePhysicalCard(bankRaw)) return false;
        if (bankMentionsOtherPlatform(bankRaw, item.platform)) return false;
        if (SmartPurposePredictor.hasExplicitMerchant(bankPayment.merchant, bankPayment.sourceApp)
                && SmartPurposePredictor.hasExplicitMerchant(item.merchant, item.platform)
                && !TransactionStore.normalizeMerchantKey(bankPayment.merchant, "")
                .equals(TransactionStore.normalizeMerchantKey(item.merchant, ""))) {
            return false;
        }
        return bankMentionsPlatform(bankRaw, item.platform)
                || gap <= SHORT_SAME_AMOUNT_BANK_WINDOW_MS;
    }

    static synchronized boolean hasMatchingUnconsumedPendingWalletReminder(Context context, ParsedPayment bankPayment) {
        if (bankPayment == null || bankPayment.amountCents <= 0) return false;
        long now = System.currentTimeMillis();
        long occurredAt = bankPayment.occurredAt > 0 ? bankPayment.occurredAt : now;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        for (PendingReminder item : pruneReminders(readReminders(prefs), now)) {
            if (item.consumed || item.amountCents != bankPayment.amountCents) continue;
            if (!isCompatibleCrossSourceType(bankPayment.type, item.type)) continue;
            long gap = Math.abs(item.occurredAt - occurredAt);
            if (gap > CROSS_SOURCE_FUSION_WINDOW_MS) continue;
            if (bankMatchesWalletReminder(bankPayment, item, gap)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 登记 0 金额银行隐藏动账提醒（如中国银行“您有1条消息 借记卡动账提醒”），
     * 短暂等待 5 秒看是否紧随微信/支付宝已支付通知，避免银行先到时立刻弹出“金额待填写”。
     */
    static synchronized boolean registerPendingZeroAmountBank(Context context, ParsedPayment bankPayment, String bankAccount) {
        if (bankPayment == null || safe(bankPayment.notificationKey).isEmpty()
                || safe(bankAccount).isEmpty() || "未确认账户".equals(bankAccount)) {
            return false;
        }
        long now = System.currentTimeMillis();
        long occurredAt = bankPayment.occurredAt > 0 ? bankPayment.occurredAt : now;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        List<PendingZeroBank> list = pruneZeroBanks(readZeroBanks(prefs), now);
        for (PendingZeroBank item : list) {
            if (item.key.equals(bankPayment.notificationKey)) {
                return false;
            }
        }
        for (PendingZeroBank item : list) {
            if (!item.consumed && bankAccount.equals(item.bankAccount)
                    && Math.abs(item.occurredAt - occurredAt) <= 5000L) {
                return false;
            }
        }
        PendingZeroBank entry = new PendingZeroBank();
        entry.key = bankPayment.notificationKey;
        entry.bankAccount = bankAccount;
        entry.bankChannel = channel(bankPayment, bankAccount);
        entry.type = safe(bankPayment.type);
        entry.rawText = safe(bankPayment.rawText);
        entry.occurredAt = occurredAt;
        entry.createdAt = now;
        entry.shown = false;
        entry.consumed = false;
        list.add(entry);
        writeZeroBanks(prefs, list);
        return true;
    }

    static synchronized boolean isPendingZeroAmountBankConsumed(Context context, String notificationKey) {
        if (safe(notificationKey).isEmpty()) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        for (PendingZeroBank item : readZeroBanks(prefs)) {
            if (notificationKey.equals(item.key)) {
                return item.consumed;
            }
        }
        return false;
    }

    static synchronized void markPendingZeroAmountBankShown(Context context, String notificationKey) {
        if (safe(notificationKey).isEmpty()) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        List<PendingZeroBank> list = pruneZeroBanks(readZeroBanks(prefs), System.currentTimeMillis());
        boolean changed = false;
        for (PendingZeroBank item : list) {
            if (notificationKey.equals(item.key)) {
                item.shown = true;
                changed = true;
            }
        }
        if (changed) writeZeroBanks(prefs, list);
    }

    /**
     * 当微信/支付宝已支付通知到达时，检查最近 30 秒内是否有先到的 0 金额银行动账提醒（如中行“借记卡动账提醒”）；
     * 若命中则核销该银行待填金额弹窗，把这笔消费直接记入对应银行卡！
     */
    static synchronized PendingZeroBank consumeMatchingPendingZeroAmountBank(Context context, ParsedPayment walletPayment) {
        if (walletPayment == null || walletPayment.amountCents <= 0 || !isWalletSource(walletPayment)) return null;
        if (!("expense".equals(walletPayment.type) || "refund".equals(walletPayment.type))) return null;
        // 钱包提现/余额宝转入/零钱充值绝不走普通消费核销，避免将提现反转记成银行卡支出
        if (containsAny(walletPayment.rawText, "提现", "转出成功", "成功转出", "转出到", "转出至",
                "转出申请", "余额宝转出", "零钱转出", "转入余额宝", "余额宝转入", "零钱充值", "转入零钱")) {
            return null;
        }
        String platform = walletPlatformOf(walletPayment);
        if (platform.isEmpty()) return null;
        long now = System.currentTimeMillis();
        long occurredAt = walletPayment.occurredAt > 0 ? walletPayment.occurredAt : now;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        List<PendingZeroBank> list = pruneZeroBanks(readZeroBanks(prefs), now);
        PendingZeroBank best = null;
        long bestGap = Long.MAX_VALUE;
        Set<String> matchedBanks = new LinkedHashSet<>();
        for (PendingZeroBank item : list) {
            if (item.consumed || safe(item.bankAccount).isEmpty()) continue;
            long gap = Math.abs(item.occurredAt - occurredAt);
            if (gap > ZERO_AMOUNT_BANK_PAIR_WINDOW_MS) continue;
            if (bankIsOfflinePhysicalCard(item.rawText) || bankMentionsOtherPlatform(item.rawText, platform)) continue;
            boolean generic = PaymentContextStore.isGenericDirectionBankNotice(item.rawText);
            if (!generic && !isCompatibleCrossSourceType(item.type, walletPayment.type)) continue;
            matchedBanks.add(item.bankAccount);
            if (gap < bestGap) {
                bestGap = gap;
                best = item;
            }
        }
        // 多家银行同时出现 0 金额动账提醒时不盲猜，避免挂错银行卡
        if (best != null && matchedBanks.size() == 1) {
            best.consumed = true;
            writeZeroBanks(prefs, list);
            NotificationHelper.cancelPending(context, best.key);
            return best;
        }
        return null;
    }

    /**
     * 当明确识别到银行与钱包之间的内部转账（如「中国银行 → 支付宝余额(余额宝)」）时，
     * 立即核销最近 30 秒内同一银行正在等待的 0 金额动账提醒，避免再弹出「金额待填写」。
     */
    static synchronized PendingZeroBank consumeMatchingPendingZeroAmountBankForBank(
            Context context, String bankAccount, long occurredAt) {
        if (context == null || safe(bankAccount).isEmpty() || "未确认账户".equals(bankAccount)) return null;
        long now = System.currentTimeMillis();
        long eventTime = occurredAt > 0 ? occurredAt : now;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        List<PendingZeroBank> list = pruneZeroBanks(readZeroBanks(prefs), now);
        PendingZeroBank best = null;
        long bestGap = Long.MAX_VALUE;
        for (PendingZeroBank item : list) {
            if (item.consumed || !bankAccount.equals(item.bankAccount)) continue;
            long gap = Math.abs(item.occurredAt - eventTime);
            if (gap > ZERO_AMOUNT_BANK_PAIR_WINDOW_MS) continue;
            if (bankIsOfflinePhysicalCard(item.rawText)) continue;
            if (gap < bestGap) {
                bestGap = gap;
                best = item;
            }
        }
        if (best != null) {
            best.consumed = true;
            writeZeroBanks(prefs, list);
            NotificationHelper.cancelPending(context, best.key);
        }
        return best;
    }

    /**
     * 当钱包转入/转出结果页（如支付宝「转入成功 ¥1000 余额宝」）未写明具体银行卡名时，
     * 仅在最近 30 秒内存在唯一匹配且方向一致的 0 金额银行动账提醒时才自动核销并借用其银行账户；
     * 若同时有多家银行 0 金额提醒或方向冲突则保持待确认，防止误扣错误银行卡。
     */
    static synchronized PendingZeroBank consumeAnyPendingZeroAmountBankForWalletTransfer(
            Context context, String platform, long occurredAt, boolean expectBankOutflow) {
        if (context == null || safe(platform).isEmpty()) return null;
        long now = System.currentTimeMillis();
        long eventTime = occurredAt > 0 ? occurredAt : now;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        List<PendingZeroBank> list = pruneZeroBanks(readZeroBanks(prefs), now);
        PendingZeroBank best = null;
        long bestGap = Long.MAX_VALUE;
        Set<String> matchedBanks = new LinkedHashSet<>();
        for (PendingZeroBank item : list) {
            if (item.consumed || safe(item.bankAccount).isEmpty()) continue;
            long gap = Math.abs(item.occurredAt - eventTime);
            if (gap > ZERO_AMOUNT_BANK_PAIR_WINDOW_MS) continue;
            if (bankIsOfflinePhysicalCard(item.rawText) || bankMentionsOtherPlatform(item.rawText, platform)) continue;
            if (!bankCompatibleWithWalletTransfer(item.rawText, platform, null, item.bankAccount)) continue;
            if (!PaymentContextStore.isGenericDirectionBankNotice(item.rawText)) {
                boolean dirOk = expectBankOutflow ? "expense".equals(item.type) : "income".equals(item.type);
                if (!dirOk) continue;
            }
            matchedBanks.add(item.bankAccount);
            if (gap < bestGap) {
                bestGap = gap;
                best = item;
            }
        }
        // 多家不同银行同时出现 0 金额提醒时存在歧义，绝不猜测，交由用户确认
        if (best != null && matchedBanks.size() == 1) {
            best.consumed = true;
            writeZeroBanks(prefs, list);
            NotificationHelper.cancelPending(context, best.key);
            return best;
        }
        return null;
    }

    /**
     * 当 0 金额银行动账提醒（如中国银行「借记卡动账提醒」）晚于云闪付/微信/支付宝已按该银行卡落账的交易到达时，
     * 在 60 秒内定位该笔尚未绑定银行渠道且方向兼容的银行卡消费/退款记录并静默融合，避免误弹「金额或账户待补全」。
     */
    static synchronized Transaction findRecentBankCardTxForZeroAmountBank(
            Context context, TransactionStore store, ParsedPayment bankPayment, String bankAccount) {
        if (bankPayment == null || store == null || safe(bankAccount).isEmpty() || "未确认账户".equals(bankAccount)) {
            return null;
        }
        String bankRaw = safe(bankPayment.rawText);
        if (bankIsOfflinePhysicalCard(bankRaw)) return null;
        boolean generic = PaymentContextStore.isGenericDirectionBankNotice(bankRaw);
        long now = System.currentTimeMillis();
        long occurredAt = bankPayment.occurredAt > 0 ? bankPayment.occurredAt : now;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> sources = readOrderedSet(prefs, KEY_SOURCES_ORDERED, "sources");

        Transaction best = null;
        long bestGap = Long.MAX_VALUE;
        for (Transaction prior : store.recent(40)) {
            if ("transfer".equals(prior.type) || "adjustment".equals(prior.type)) continue;
            if (!isWalletPlatform(prior.sourceApp)) continue;
            if (!bankAccount.equals(prior.accountName)) continue;
            if (hasAnyBankSourceInSet(sources, prior.id)) continue;
            if (bankMentionsOtherPlatform(bankRaw, prior.sourceApp)) continue;
            if (!generic && !isCompatibleCrossSourceType(bankPayment.type, prior.type)) continue;
            long gap = Math.abs(prior.occurredAt - occurredAt);
            if (gap > LATE_ZERO_AMOUNT_BANK_MIGRATE_WINDOW_MS) continue;
            if (gap < bestGap) {
                bestGap = gap;
                best = prior;
            }
        }
        return best;
    }

    /**
     * 当 0 金额银行动账提醒晚于内部转账（如「中国银行 -> 支付宝余额」）到达时，
     * 在 60 秒内定位该笔尚未绑定银行渠道且方向兼容的内部转账并静默融合，避免弹出「金额待填写」。
     */
    static synchronized Transaction findRecentTransferForZeroAmountBank(
            Context context, TransactionStore store, ParsedPayment bankPayment, String bankAccount) {
        if (bankPayment == null || store == null || safe(bankAccount).isEmpty() || "未确认账户".equals(bankAccount)) {
            return null;
        }
        String bankRaw = safe(bankPayment.rawText);
        if (bankIsOfflinePhysicalCard(bankRaw)) return null;
        boolean generic = PaymentContextStore.isGenericDirectionBankNotice(bankRaw);
        long now = System.currentTimeMillis();
        long occurredAt = bankPayment.occurredAt > 0 ? bankPayment.occurredAt : now;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> sources = readOrderedSet(prefs, KEY_SOURCES_ORDERED, "sources");

        Transaction best = null;
        long bestGap = Long.MAX_VALUE;
        for (Transaction prior : store.recent(40)) {
            if (!"transfer".equals(prior.type)) continue;
            boolean asFrom = bankAccount.equals(prior.accountName);
            boolean asTo = bankAccount.equals(prior.targetAccountName);
            if (!asFrom && !asTo) continue;
            if (!generic) {
                if ("expense".equals(bankPayment.type) && !asFrom) continue;
                if ("income".equals(bankPayment.type) && !asTo) continue;
            }
            if (hasAnyBankSourceInSet(sources, prior.id)) continue;
            long gap = Math.abs(prior.occurredAt - occurredAt);
            if (gap > LATE_ZERO_AMOUNT_BANK_MIGRATE_WINDOW_MS) continue;
            if (gap < bestGap) {
                bestGap = gap;
                best = prior;
            }
        }
        return best;
    }

    /**
     * 当余额宝/零钱转入先以 income 落账（未写明扣款银行卡），60 秒内收到 0 金额银行动账提醒时，
     * 仅在唯一匹配且方向允许（非明确银行入账）时才定位该记录，以便原子升级为「银行卡 -> 钱包」内部转账。
     */
    static synchronized Transaction findRecentWalletTopUpForZeroAmountBank(
            Context context, TransactionStore store, ParsedPayment bankPayment, String bankAccount) {
        if (bankPayment == null || store == null || safe(bankAccount).isEmpty() || "未确认账户".equals(bankAccount)) {
            return null;
        }
        String bankRaw = safe(bankPayment.rawText);
        if (bankIsOfflinePhysicalCard(bankRaw)) return null;
        if (!PaymentContextStore.isGenericDirectionBankNotice(bankRaw) && !"expense".equals(bankPayment.type)) {
            return null;
        }
        long now = System.currentTimeMillis();
        long occurredAt = bankPayment.occurredAt > 0 ? bankPayment.occurredAt : now;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> sources = readOrderedSet(prefs, KEY_SOURCES_ORDERED, "sources");

        Transaction best = null;
        int matchCount = 0;
        for (Transaction prior : store.recent(40)) {
            if (!"income".equals(prior.type)) continue;
            if (!("支付宝余额".equals(prior.accountName) || "微信零钱".equals(prior.accountName))) continue;
            if (hasAnyBankSourceInSet(sources, prior.id)) continue;
            String priorRaw = safe(prior.rawText);
            boolean looksTopUp = ("支付宝余额".equals(prior.accountName)
                    && (priorRaw.contains("余额宝") || priorRaw.contains("转入余额") || priorRaw.contains("余额充值"))
                    && containsAny(priorRaw, "转入", "存入", "充值"))
                    || ("微信零钱".equals(prior.accountName) && containsAny(priorRaw, "零钱充值", "转入零钱", "充值成功"));
            if (!looksTopUp) continue;
            if (!bankCompatibleWithWalletTransfer(bankRaw, prior.sourceApp, priorRaw, bankAccount)) continue;
            long gap = Math.abs(prior.occurredAt - occurredAt);
            if (gap > LATE_ZERO_AMOUNT_BANK_MIGRATE_WINDOW_MS) continue;
            matchCount++;
            best = prior;
        }
        return matchCount == 1 ? best : null;
    }

    /**
     * 当余额宝/零钱转出或提现先以 expense 落账（未写明收款银行卡），60 秒内收到 0 金额银行动账提醒时，
     * 仅在唯一匹配且方向允许（非明确银行支出）时才定位该记录，以便原子升级为「钱包 -> 银行卡」内部转账并移出支出。
     */
    static synchronized Transaction findRecentWalletWithdrawForZeroAmountBank(
            Context context, TransactionStore store, ParsedPayment bankPayment, String bankAccount) {
        if (bankPayment == null || store == null || safe(bankAccount).isEmpty() || "未确认账户".equals(bankAccount)) {
            return null;
        }
        String bankRaw = safe(bankPayment.rawText);
        if (bankIsOfflinePhysicalCard(bankRaw)) return null;
        if (!PaymentContextStore.isGenericDirectionBankNotice(bankRaw) && !"income".equals(bankPayment.type)) {
            return null;
        }
        long now = System.currentTimeMillis();
        long occurredAt = bankPayment.occurredAt > 0 ? bankPayment.occurredAt : now;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> sources = readOrderedSet(prefs, KEY_SOURCES_ORDERED, "sources");

        Transaction best = null;
        int matchCount = 0;
        for (Transaction prior : store.recent(40)) {
            if (!"expense".equals(prior.type)) continue;
            if (!("支付宝余额".equals(prior.accountName) || "微信零钱".equals(prior.accountName))) continue;
            if (hasAnyBankSourceInSet(sources, prior.id)) continue;
            String priorRaw = safe(prior.rawText);
            boolean looksWithdraw = ("支付宝余额".equals(prior.accountName)
                    && (priorRaw.contains("余额宝") || priorRaw.contains("支付宝提现") || priorRaw.contains("余额提现"))
                    && containsAny(priorRaw, "转出", "提现"))
                    || ("微信零钱".equals(prior.accountName) && containsAny(priorRaw, "零钱提现", "零钱转出", "提现成功"));
            if (!looksWithdraw) continue;
            if (!bankCompatibleWithWalletTransfer(bankRaw, prior.sourceApp, priorRaw, bankAccount)) continue;
            long gap = Math.abs(prior.occurredAt - occurredAt);
            if (gap > LATE_ZERO_AMOUNT_BANK_MIGRATE_WINDOW_MS) continue;
            matchCount++;
            best = prior;
        }
        return matchCount == 1 ? best : null;
    }

    /**
     * 当 0 金额银行推送迟到（超过 5 秒宽限期，微信已经按默认零钱记成试探账单）时，
     * 在 60 秒内定位该笔尚未绑定银行的试探零钱账单，以便原子迁移为真实银行卡扣款。
     */
    static synchronized Transaction findTentativeWalletForZeroAmountBank(Context context, TransactionStore store,
                                                                         ParsedPayment bankPayment, String bankAccount) {
        if (bankPayment == null || store == null || safe(bankAccount).isEmpty() || "未确认账户".equals(bankAccount)) {
            return null;
        }
        String bankRaw = safe(bankPayment.rawText);
        if (bankIsOfflinePhysicalCard(bankRaw)) return null;
        long now = System.currentTimeMillis();
        long occurredAt = bankPayment.occurredAt > 0 ? bankPayment.occurredAt : now;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> sources = readOrderedSet(prefs, KEY_SOURCES_ORDERED, "sources");
        LinkedHashSet<String> tentativeWallets = readOrderedSet(prefs, KEY_TENTATIVE_WALLETS, null);
        boolean generic = PaymentContextStore.isGenericDirectionBankNotice(bankRaw);

        Transaction best = null;
        long bestGap = Long.MAX_VALUE;
        for (Transaction prior : store.recent(40)) {
            if (!isWalletPlatform(prior.sourceApp)) continue;
            if (!isWalletAccountForPlatform(prior.accountName, prior.sourceApp)) continue;
            if (!tentativeWallets.contains(String.valueOf(prior.id))) continue;
            if (hasAnyBankSourceInSet(sources, prior.id)) continue;
            if (ClassificationRules.hasExplicitWalletProof(prior.rawText, prior.accountName)) continue;
            if (bankMentionsOtherPlatform(bankRaw, prior.sourceApp)) continue;
            boolean typeOk = generic
                    ? ("expense".equals(prior.type) || "refund".equals(prior.type))
                    : isCompatibleCrossSourceType(prior.type, bankPayment.type);
            if (!typeOk) continue;
            long gap = Math.abs(prior.occurredAt - occurredAt);
            if (gap > LATE_ZERO_AMOUNT_BANK_MIGRATE_WINDOW_MS) continue;
            if (gap < bestGap) {
                bestGap = gap;
                best = prior;
            }
        }
        return best;
    }

    private static boolean hasConflictingOrderOrMerchant(String oldRaw, String oldMerchant, String oldSource,
                                                         String newRaw, String newMerchant, String newSource) {
        String oldOrder = orderReference(oldRaw);
        String newOrder = orderReference(newRaw);
        if (!oldOrder.isEmpty() && !newOrder.isEmpty() && !oldOrder.equals(newOrder)) {
            return true;
        }
        boolean oldExplicit = SmartPurposePredictor.hasExplicitMerchant(oldMerchant, oldSource);
        boolean newExplicit = SmartPurposePredictor.hasExplicitMerchant(newMerchant, newSource);
        return oldExplicit && newExplicit
                && !TransactionStore.normalizeMerchantKey(oldMerchant, "")
                .equals(TransactionStore.normalizeMerchantKey(newMerchant, ""));
    }

    static String orderReference(String raw) {
        Matcher match = ORDER_REF_PATTERN.matcher(safe(raw));
        return match.find() ? match.group(1) : "";
    }

    static synchronized long handledTransactionId(Context context, ParsedPayment payment) {
        if (payment == null) return -1L;
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getLong("tx:" + safe(payment.notificationKey), -1L);
    }

    static synchronized boolean hasSource(Context context, long id, ParsedPayment payment) {
        return hasSource(context, id, payment, "");
    }

    static synchronized boolean hasSource(Context context, long id, ParsedPayment payment, String resolvedAccount) {
        if (payment == null) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> sources = readOrderedSet(prefs, KEY_SOURCES_ORDERED, "sources");
        String effective = safe(resolvedAccount);
        if (effective.isEmpty() || "未确认账户".equals(effective)) {
            effective = ClassificationRules.inferAccount(payment.rawText, payment.sourceApp);
            if ("未确认账户".equals(effective)) effective = "";
        }
        return sources.contains(id + "|" + channel(payment, effective));
    }

    static synchronized boolean hasPlatformSource(Context context, long id, String platform) {
        if (id <= 0 || safe(platform).isEmpty()) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> sources = readOrderedSet(prefs, KEY_SOURCES_ORDERED, "sources");
        return hasPlatformSourceInSet(sources, id, platform);
    }

    static synchronized boolean hasAnyWalletSource(Context context, long id) {
        if (id <= 0) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> sources = readOrderedSet(prefs, KEY_SOURCES_ORDERED, "sources");
        return hasAnyWalletSourceInSet(sources, id);
    }

    static synchronized boolean hasAnyBankSource(Context context, long id) {
        if (id <= 0) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> sources = readOrderedSet(prefs, KEY_SOURCES_ORDERED, "sources");
        return hasAnyBankSourceInSet(sources, id);
    }

    static boolean hasConflictingOrder(String oldRaw, String newRaw) {
        String oldOrder = orderReference(oldRaw);
        String newOrder = orderReference(newRaw);
        return !oldOrder.isEmpty() && !newOrder.isEmpty() && !oldOrder.equals(newOrder);
    }

    private static boolean hasPlatformSourceInSet(Set<String> sources, long id, String platform) {
        if (sources == null) return false;
        return sources.contains(id + "|" + platform + ":access")
                || sources.contains(id + "|" + platform + ":notify");
    }

    private static boolean hasAnyWalletSourceInSet(Set<String> sources, long id) {
        return hasPlatformSourceInSet(sources, id, "微信")
                || hasPlatformSourceInSet(sources, id, "支付宝");
    }

    private static boolean hasOtherWalletPlatformInSet(Set<String> sources, long id, String platform) {
        String other = "微信".equals(platform) ? "支付宝" : ("支付宝".equals(platform) ? "微信" : "");
        return !other.isEmpty() && hasPlatformSourceInSet(sources, id, other);
    }

    private static boolean hasAnyBankSourceInSet(Set<String> sources, long id) {
        if (sources == null) return false;
        String appPrefix = id + "|bank_app:";
        String smsPrefix = id + "|bank_sms:";
        for (String s : sources) {
            if (s.startsWith(appPrefix) || s.startsWith(smsPrefix)) return true;
        }
        return false;
    }

    private static boolean hasOtherBankSourceInSet(Set<String> sources, long id, String bankAccount) {
        if (sources == null) return false;
        String appPrefix = id + "|bank_app:";
        String smsPrefix = id + "|bank_sms:";
        for (String s : sources) {
            if (s.startsWith(appPrefix) && !s.substring(appPrefix.length()).equals(bankAccount)) return true;
            if (s.startsWith(smsPrefix) && !s.substring(smsPrefix.length()).equals(bankAccount)) return true;
        }
        return false;
    }

    static boolean isWalletPlatform(String sourceApp) {
        return "微信".equals(sourceApp) || "支付宝".equals(sourceApp)
                || "淘宝".equals(sourceApp) || "云闪付".equals(sourceApp);
    }

    static boolean isWalletSource(ParsedPayment payment) {
        return !walletPlatformOf(payment).isEmpty();
    }

    static String walletPlatformOf(ParsedPayment payment) {
        if (payment == null) return "";
        if ("微信".equals(payment.sourceApp) || "com.tencent.mm".equals(payment.sourcePackage)) return "微信";
        if ("支付宝".equals(payment.sourceApp) || "com.eg.android.AlipayGphone".equals(payment.sourcePackage)) return "支付宝";
        if ("淘宝".equals(payment.sourceApp) || "com.taobao.taobao".equals(payment.sourcePackage)) return "淘宝";
        if ("云闪付".equals(payment.sourceApp) || "com.unionpay".equals(payment.sourcePackage)) return "云闪付";
        return "";
    }

    private static boolean isCompatibleWalletPair(String platformA, String platformB) {
        String a = safe(platformA);
        String b = safe(platformB);
        if (a.isEmpty() || b.isEmpty()) return false;
        if (a.equals(b)) return true;
        return ("淘宝".equals(a) && ("支付宝".equals(b) || "微信".equals(b) || "云闪付".equals(b)))
                || ("淘宝".equals(b) && ("支付宝".equals(a) || "微信".equals(a) || "云闪付".equals(a)));
    }

    static boolean isWalletAccountForPlatform(String accountName, String platform) {
        if ("微信".equals(platform)) return "微信零钱".equals(accountName);
        if ("支付宝".equals(platform)) return "支付宝余额".equals(accountName);
        return false;
    }

    static boolean isBankTransaction(String sourceApp, String accountName) {
        String src = safe(sourceApp);
        if (isWalletPlatform(src) || "手动".equals(src) || "智能记账".equals(src)) return false;
        return src.endsWith("银行")
                || src.contains("银行动账")
                || (PaymentParser.isSmsPackage(src) && ClassificationRules.isBankAccountName(accountName));
    }

    static boolean bankMentionsPlatform(String bankRaw, String platform) {
        String lower = safe(bankRaw).toLowerCase(Locale.CHINA);
        if ("微信".equals(platform)) {
            return containsAny(lower, "微信", "财付通", "tenpay");
        }
        if ("支付宝".equals(platform)) {
            return containsAny(lower, "支付宝", "蚂蚁", "alipay");
        }
        if ("云闪付".equals(platform)) {
            return containsAny(lower, "云闪付", "unionpay", "银联");
        }
        if ("淘宝".equals(platform)) {
            return containsAny(lower, "淘宝", "天猫", "taobao", "支付宝", "蚂蚁", "alipay");
        }
        return false;
    }

    static boolean bankMentionsOtherPlatform(String bankRaw, String platform) {
        String lower = safe(bankRaw).toLowerCase(Locale.CHINA);
        boolean explicitUnionPay = containsAny(lower, "云闪付", "unionpay");
        if ("微信".equals(platform)) {
            return (bankMentionsPlatform(bankRaw, "支付宝") || explicitUnionPay)
                    && !bankMentionsPlatform(bankRaw, "微信");
        }
        if ("支付宝".equals(platform)) {
            return (bankMentionsPlatform(bankRaw, "微信") || explicitUnionPay)
                    && !bankMentionsPlatform(bankRaw, "支付宝");
        }
        if ("云闪付".equals(platform)) {
            return (bankMentionsPlatform(bankRaw, "微信") || bankMentionsPlatform(bankRaw, "支付宝"))
                    && !explicitUnionPay;
        }
        return false;
    }

    static boolean bankMentionsOnlineChannel(String bankRaw) {
        String lower = safe(bankRaw).toLowerCase(Locale.CHINA);
        return containsAny(lower, "快捷支付", "网上支付", "网络支付", "网联", "银联在线", "代扣", "第三方支付", "线上支付");
    }

    /**
     * 线下实体刷卡 / POS / ATM / 手机 Pay 等明确非微信/支付宝/云闪付 App 的银行卡交易，绝不与钱包账单合并。
     */
    static boolean bankIsOfflinePhysicalCard(String bankRaw) {
        String lower = safe(bankRaw).toLowerCase(Locale.CHINA);
        if (containsAny(lower, "微信", "财付通", "tenpay", "支付宝", "蚂蚁", "alipay",
                "淘宝", "天猫", "taobao", "云闪付", "unionpay")) {
            return false;
        }
        return containsAny(lower, "刷卡", "pos", "atm", "取现", "柜面", "apple pay", "mi pay", "小米pay");
    }

    /**
     * 校验一条 0 金额银行通知是否允许与微信/支付宝充值或提现配对，
     * 防止无关银行入账（如工资、跨行转账、他行入账提醒）错误绑定到钱包提现/充值记录。
     */
    static boolean bankCompatibleWithWalletTransfer(String bankRaw, String walletPlatform,
                                                    String priorWalletRaw, String bankAccount) {
        String raw = safe(bankRaw);
        if (bankIsOfflinePhysicalCard(raw) || bankMentionsOtherPlatform(raw, walletPlatform)) {
            return false;
        }
        // 若钱包原通知已经点名了另一家银行，绝不能绑定到当前银行
        if (priorWalletRaw != null && !priorWalletRaw.isEmpty() && bankAccount != null && !bankAccount.isEmpty()) {
            String priorBank = ClassificationRules.extractBankForTransfer(priorWalletRaw);
            if (priorBank != null && !priorBank.equals(bankAccount)) {
                return false;
            }
        }
        // 明确非钱包流转的银行动账关键词直接排除
        if (containsAny(raw, "工资", "代发", "薪酬", "奖金", "结息", "利息", "分红", "理财", "基金",
                "黄金", "积存金", "公积金", "社保", "医保", "房贷", "车贷", "还款", "跨行",
                "退税", "报销", "退款", "退货", "消费", "刷卡", "缴费", "水电", "话费")) {
            return false;
        }
        // 纯隐私通用动账提示（如中行“借记卡动账提醒”）允许在唯一匹配窗口内配对；
        // 但若银行通知本身已带方向/摘要文案，则必须显式核对到对应钱包或线上/提现/充值渠道，避免无关入账误配
        if (PaymentContextStore.isGenericDirectionBankNotice(raw)) {
            return true;
        }
        return bankMentionsPlatform(raw, walletPlatform)
                || bankMentionsOnlineChannel(raw)
                || containsAny(raw, "提现", "充值", "余额宝", "零钱", "备付金", "第三方");
    }

    static boolean isCompatibleCrossSourceType(String typeA, String typeB) {
        String a = safe(typeA);
        String b = safe(typeB);
        if ("transfer".equals(a) || "adjustment".equals(a) || "transfer".equals(b) || "adjustment".equals(b)) {
            return false;
        }
        if (a.equals(b)) return !a.isEmpty();
        return ("refund".equals(a) && "income".equals(b)) || ("income".equals(a) && "refund".equals(b));
    }

    private static boolean isSmsNotificationKey(String key) {
        if (key == null || !key.startsWith("notify:")) return false;
        int second = key.indexOf(':', 7);
        if (second <= 7) return false;
        String pkg = key.substring(7, second);
        return PaymentParser.isSmsPackage(pkg);
    }

    private static List<PendingReminder> readReminders(SharedPreferences prefs) {
        List<PendingReminder> result = new ArrayList<>();
        String json = prefs.getString(KEY_PENDING_REMINDERS, null);
        if (json == null || json.isEmpty()) return result;
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o == null) continue;
                PendingReminder item = new PendingReminder();
                item.key = o.optString("k", "");
                item.platform = o.optString("p", "");
                item.type = o.optString("t", "");
                item.amountCents = o.optLong("a", 0L);
                item.occurredAt = o.optLong("o", 0L);
                item.createdAt = o.optLong("c", 0L);
                item.merchant = o.optString("m", "");
                item.capture = o.optString("cap", "notify");
                item.shown = o.optBoolean("s", false);
                item.consumed = o.optBoolean("x", false);
                if (!item.key.isEmpty()) result.add(item);
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    private static List<PendingReminder> pruneReminders(List<PendingReminder> items, long now) {
        List<PendingReminder> kept = new ArrayList<>();
        for (PendingReminder item : items) {
            if (now - item.createdAt <= REMINDER_RETENTION_MS) {
                kept.add(item);
            }
        }
        while (kept.size() > MAX_REMINDERS) kept.remove(0);
        return kept;
    }

    private static void writeReminders(SharedPreferences prefs, List<PendingReminder> items) {
        JSONArray array = new JSONArray();
        for (PendingReminder item : items) {
            try {
                JSONObject o = new JSONObject();
                o.put("k", item.key);
                o.put("p", item.platform);
                o.put("t", item.type);
                o.put("a", item.amountCents);
                o.put("o", item.occurredAt);
                o.put("c", item.createdAt);
                o.put("m", item.merchant);
                o.put("cap", item.capture);
                o.put("s", item.shown);
                o.put("x", item.consumed);
                array.put(o);
            } catch (Exception ignored) {
            }
        }
        prefs.edit().putString(KEY_PENDING_REMINDERS, array.toString()).apply();
    }

    private static List<PendingZeroBank> readZeroBanks(SharedPreferences prefs) {
        List<PendingZeroBank> result = new ArrayList<>();
        String json = prefs.getString(KEY_PENDING_ZERO_BANKS, null);
        if (json == null || json.isEmpty()) return result;
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o == null) continue;
                PendingZeroBank item = new PendingZeroBank();
                item.key = o.optString("k", "");
                item.bankAccount = o.optString("b", "");
                item.bankChannel = o.optString("ch", "");
                item.type = o.optString("t", "");
                item.rawText = o.optString("r", "");
                item.occurredAt = o.optLong("o", 0L);
                item.createdAt = o.optLong("c", 0L);
                item.shown = o.optBoolean("s", false);
                item.consumed = o.optBoolean("x", false);
                if (!item.key.isEmpty()) result.add(item);
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    private static List<PendingZeroBank> pruneZeroBanks(List<PendingZeroBank> items, long now) {
        List<PendingZeroBank> kept = new ArrayList<>();
        for (PendingZeroBank item : items) {
            if (now - item.createdAt <= REMINDER_RETENTION_MS) {
                kept.add(item);
            }
        }
        while (kept.size() > MAX_REMINDERS) kept.remove(0);
        return kept;
    }

    private static void writeZeroBanks(SharedPreferences prefs, List<PendingZeroBank> items) {
        JSONArray array = new JSONArray();
        for (PendingZeroBank item : items) {
            try {
                JSONObject o = new JSONObject();
                o.put("k", item.key);
                o.put("b", item.bankAccount);
                o.put("ch", item.bankChannel);
                o.put("t", item.type);
                o.put("r", item.rawText);
                o.put("o", item.occurredAt);
                o.put("c", item.createdAt);
                o.put("s", item.shown);
                o.put("x", item.consumed);
                array.put(o);
            } catch (Exception ignored) {
            }
        }
        prefs.edit().putString(KEY_PENDING_ZERO_BANKS, array.toString()).apply();
    }

    private static LinkedHashSet<String> readOrderedSet(SharedPreferences prefs, String jsonKey, String legacySetKey) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        String json = prefs.getString(jsonKey, null);
        if (json != null && json.length() > 0) {
            try {
                JSONArray array = new JSONArray(json);
                for (int i = 0; i < array.length(); i++) {
                    String item = array.optString(i, "");
                    if (!item.isEmpty()) result.add(item);
                }
                return result;
            } catch (Exception ignored) {
            }
        }
        if (legacySetKey != null) {
            Set<String> legacy = prefs.getStringSet(legacySetKey, null);
            if (legacy != null) {
                result.addAll(legacy);
            }
        }
        return result;
    }

    private static String encodeOrderedSet(LinkedHashSet<String> items) {
        JSONArray array = new JSONArray();
        for (String item : items) {
            array.put(item);
        }
        return array.toString();
    }

    static String channel(ParsedPayment payment, String resolvedAccount) {
        if (payment == null) return "";
        boolean access = safe(payment.notificationKey).startsWith("access:");
        String wallet = walletPlatformOf(payment);
        if (!wallet.isEmpty()) {
            return wallet + (access ? ":access" : ":notify");
        }
        if (PaymentContextStore.isBankSource(payment) || ClassificationRules.isBankAccountName(resolvedAccount)) {
            String bankKey = (!safe(resolvedAccount).isEmpty() && !"未确认账户".equals(resolvedAccount))
                    ? resolvedAccount : safe(payment.sourceApp);
            return (PaymentParser.isSmsPackage(payment.sourcePackage) ? "bank_sms:" : "bank_app:") + bankKey;
        }
        return safe(payment.sourceApp) + (access ? ":access" : ":notify");
    }

    private static void trim(LinkedHashSet<String> keys) {
        while (keys.size() > MAX_KEYS) keys.remove(keys.iterator().next());
    }

    // Compatibility methods retained for existing callers.
    static boolean shouldSkipWechatAfterRecentBank(Context context, ParsedPayment payment) { return false; }
    static boolean shouldWaitForPossibleBankPayment(Context context, ParsedPayment payment) { return false; }
    static long crossSourceWindowMs() { return WALLET_DEFER_MS; }
    static void rememberBankExpense(Context context, ParsedPayment payment) {}
    static void rememberBankIncome(Context context, ParsedPayment payment) {}
    static void rememberBankSeen(Context context) {}
    static boolean wasBankRecentlySeen(Context context) { return false; }
    static boolean isWechatExpense(ParsedPayment payment) {
        return payment != null && "微信".equals(payment.sourceApp) && "expense".equals(payment.type);
    }
    static boolean isWechatRefundIncome(ParsedPayment payment) {
        return payment != null && "微信".equals(payment.sourceApp)
                && ("income".equals(payment.type) || "refund".equals(payment.type))
                && containsAny(payment.rawText, "退款", "退回");
    }
    static boolean isBankIncome(ParsedPayment payment) {
        return payment != null && "income".equals(payment.type) && PaymentContextStore.isBankSource(payment);
    }

    private static boolean containsAny(String raw, String... words) {
        for (String word : words) if (safe(raw).contains(word)) return true;
        return false;
    }
    private static String safe(String value) { return value == null ? "" : value; }
}
