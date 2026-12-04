package com.personal.xiaomiledger;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;

/** Dedupe delivery identities with deterministic FIFO eviction. */
final class RecentPaymentGate {
    private static final String PREFS = "recent_payment_gate_v2";
    private static final String KEY_HANDLED_ORDERED = "keys_ordered";
    private static final String KEY_SOURCES_ORDERED = "sources_ordered";
    private static final String KEY_REMINDED_ORDERED = "reminded_ordered";
    private static final int MAX_KEYS = 240;
    private static final long FUSION_WINDOW_MS = 90000L;
    private static final Pattern ORDER_REF_PATTERN = Pattern.compile("(?:交易单号|订单号|商户单号)[:：\\s]*([a-zA-Z0-9-]{4,})");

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
        if (payment == null) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> sources = readOrderedSet(prefs, KEY_SOURCES_ORDERED, "sources");
        sources.add(id + "|" + channel(payment));
        trim(sources);
        prefs.edit().putString(KEY_SOURCES_ORDERED, encodeOrderedSet(sources))
                .remove("sources")
                .putLong("tx:" + safe(payment.notificationKey), id).apply();
    }

    static synchronized Transaction findFusionCandidate(Context context, TransactionStore store, Transaction incoming, ParsedPayment payment) {
        if (incoming.amountCents <= 0) return null;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        LinkedHashSet<String> sources = readOrderedSet(prefs, KEY_SOURCES_ORDERED, "sources");
        List<Transaction> recent = store.recent(120);
        for (Transaction prior : recent) {
            if (!safe(prior.type).equals(incoming.type) || prior.amountCents != incoming.amountCents
                    || !safe(prior.accountName).equals(incoming.accountName)
                    || Math.abs(prior.occurredAt - incoming.occurredAt) > FUSION_WINDOW_MS) continue;
            // Each bill consumes each delivery channel once. Other bills may still need this source.
            if (sources.contains(prior.id + "|" + channel(payment))) continue;
            boolean differentSource = !safe(prior.sourceApp).equals(payment.sourceApp);
            boolean oppositeCapture = safe(prior.notificationKey).startsWith("access:")
                    != safe(payment.notificationKey).startsWith("access:");
            if (!differentSource && !oppositeCapture) continue;
            if (!differentSource) {
                String oldOrder = orderReference(prior.rawText), newOrder = orderReference(incoming.rawText);
                if (!oldOrder.isEmpty() && !newOrder.isEmpty() && !oldOrder.equals(newOrder)) continue;
            }
            boolean oldMerchant = SmartPurposePredictor.hasExplicitMerchant(prior.merchant, prior.sourceApp);
            boolean newMerchant = SmartPurposePredictor.hasExplicitMerchant(incoming.merchant, incoming.sourceApp);
            if (oldMerchant && newMerchant && !TransactionStore.normalizeMerchantKey(prior.merchant, "")
                    .equals(TransactionStore.normalizeMerchantKey(incoming.merchant, ""))) continue;
            if (differentSource) {
                boolean oldBank = safe(prior.sourceApp).endsWith("银行");
                boolean newBank = PaymentContextStore.isBankSource(payment);
                if (oldBank == newBank) continue;
                String walletSource = oldBank ? incoming.sourceApp : prior.sourceApp;
                String walletRaw = oldBank ? incoming.rawText : prior.rawText;
                if (!("微信".equals(walletSource) || "支付宝".equals(walletSource))
                        || !safe(walletRaw).contains(incoming.accountName)) continue;
                String bankRaw = oldBank ? prior.rawText : incoming.rawText;
                if ("微信".equals(walletSource) && containsAny(bankRaw, "支付宝", "蚂蚁")) continue;
                if ("支付宝".equals(walletSource) && containsAny(bankRaw, "微信", "财付通")) continue;
            } else {
                // Notification + page fusion needs merchant evidence and a short delivery gap.
                if (!oldMerchant || !newMerchant
                        || Math.abs(prior.occurredAt - incoming.occurredAt) > 10000L) continue;
            }
            // enrichRecentTransaction searches a +/-1ms interval: refuse timestamp collisions.
            for (Transaction other : recent) {
                if (other.id != prior.id && other.amountCents == prior.amountCents
                        && safe(other.type).equals(prior.type) && safe(other.accountName).equals(prior.accountName)
                        && Math.abs(other.occurredAt - prior.occurredAt) <= 1L) return null;
            }
            return prior;
        }
        return null;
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
        if (payment == null) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return readOrderedSet(prefs, KEY_SOURCES_ORDERED, "sources").contains(id + "|" + channel(payment));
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

    private static String channel(ParsedPayment payment) {
        return safe(payment.sourceApp) + (safe(payment.notificationKey).startsWith("access:") ? ":access" : ":notify");
    }

    private static void trim(LinkedHashSet<String> keys) {
        while (keys.size() > MAX_KEYS) keys.remove(keys.iterator().next());
    }

    // Compatibility methods deliberately do not suppress or delay a purchase based on bank activity.
    static boolean shouldSkipWechatAfterRecentBank(Context context, ParsedPayment payment) { return false; }
    static boolean shouldWaitForPossibleBankPayment(Context context, ParsedPayment payment) { return false; }
    static long crossSourceWindowMs() { return 2000L; }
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
