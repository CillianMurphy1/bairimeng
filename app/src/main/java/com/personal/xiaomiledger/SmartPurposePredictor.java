package com.personal.xiaomiledger;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Local predictions only. Habit keys and buckets match the v7 store's learning path. */
final class SmartPurposePredictor {
    static final class PurposeSuggestion {
        final String tag;
        final String category;
        final String emoji;
        final String reason;
        final int score;

        PurposeSuggestion(String tag, String category, String emoji, String reason, int score) {
            this.tag = tag;
            this.category = category;
            this.emoji = emoji;
            this.reason = reason;
            this.score = score;
        }
    }

    private static final String[][] EXPENSE = {
            {"早餐", "三餐", "🥣"}, {"午餐", "三餐", "🍱"}, {"晚餐", "三餐", "🍚"},
            {"夜宵", "三餐", "🍜"}, {"零食", "零食", "🍪"}, {"饮品", "零食", "🥤"},
            {"洗衣服", "日用品", "🧺"}, {"洗澡", "日用品", "🚿"}, {"交通", "交通", "🚌"},
            {"日用品", "日用品", "🧻"}, {"外卖", "三餐", "🛵"}, {"购物", "日用品", "🛍"},
            {"医疗", "医疗", "💊"}, {"娱乐", "娱乐", "🎮"}, {"其它", "其它", "📝"}
    };
    private static final String[][] INCOME = {
            {"工资", "工资", "💰"}, {"生活费", "生活费", "🏠"}, {"收红包", "收红包", "🧧"},
            {"退款", "其它", "↩"}, {"外快", "外快", "✨"}, {"其它", "其它", "📝"}
    };

    private SmartPurposePredictor() {}

    static List<PurposeSuggestion> predict(TransactionStore store, Transaction tx) {
        Map<String, PurposeSuggestion> candidates = new LinkedHashMap<>();
        if (tx == null) return new ArrayList<>();
        boolean income = "income".equals(tx.type) || "refund".equals(tx.type);
        for (String[] item : income ? INCOME : EXPENSE) {
            candidates.put(item[0], new PurposeSuggestion(item[0], item[1], item[2], "常用用途", 5));
        }
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(tx.occurredAt > 0 ? tx.occurredAt : System.currentTimeMillis());
        int minute = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE);
        if (!income) {
            if (minute >= 300 && minute < 600) boost(candidates, 50, "早餐时段", "早餐");
            if (minute >= 630 && minute < 840) boost(candidates, 50, "午餐时段", "午餐");
            if (minute >= 840 && minute < 1020) boost(candidates, 35, "下午茶时段", "零食", "饮品");
            if (minute >= 1020 && minute < 1260) boost(candidates, 50, "晚餐时段", "晚餐");
            if (minute >= 1260 || minute < 300) boost(candidates, 35, "夜间常用", "夜宵", "洗澡", "洗衣服");
            if (tx.amountCents > 0 && tx.amountCents <= 500) {
                boost(candidates, 65, "五元以内小额", "洗澡", "洗衣服", "饮品", "零食", "交通");
            } else if (tx.amountCents > 500 && tx.amountCents <= 1500) {
                boost(candidates, 30, "常见小额消费", "早餐", "零食", "饮品", "午餐", "晚餐");
            } else if (tx.amountCents > 1500 && tx.amountCents <= 3500) {
                boost(candidates, 40, "常见用餐金额", "午餐", "晚餐", "外卖");
            }
        }
        String text = (safe(tx.merchant) + " " + safe(tx.rawText)).toLowerCase(Locale.CHINA);
        if (income) {
            keyword(candidates, text, "工资", "工资", "薪资", "薪水", "代发");
            keyword(candidates, text, "生活费", "生活费", "收到转账", "转账已收款");
            keyword(candidates, text, "收红包", "红包");
            keyword(candidates, text, "退款", "退款", "退回", "退货");
            keyword(candidates, text, "外快", "兼职", "稿费", "外快", "报酬");
        } else {
            keyword(candidates, text, "洗衣服", "洗衣", "丰巢", "洗烘");
            keyword(candidates, text, "洗澡", "水控", "澡堂", "洗澡", "淋浴", "热水");
            keyword(candidates, text, "早餐", "早餐", "早饭", "包子", "豆浆");
            keyword(candidates, text, "午餐", "午餐", "午饭");
            keyword(candidates, text, "晚餐", "晚餐", "晚饭");
            keyword(candidates, text, "夜宵", "夜宵", "宵夜");
            keyword(candidates, text, "饮品", "瑞幸", "蜜雪", "星巴克", "奶茶", "咖啡", "饮品", "茶百道");
            keyword(candidates, text, "零食", "零食", "饼干", "薯片", "水果");
            keyword(candidates, text, "交通", "长安通", "地铁", "公交", "滴滴", "打车", "乘车");
            keyword(candidates, text, "外卖", "美团", "饿了么", "外卖");
            keyword(candidates, text, "日用品", "超市", "便利店", "日用品", "百货");
            keyword(candidates, text, "购物", "淘宝", "天猫", "京东", "拼多多", "购物");
            keyword(candidates, text, "医疗", "医院", "药店", "门诊", "医药");
            keyword(candidates, text, "娱乐", "电影", "游戏", "影院", "音乐", "ktv");
            if (text.contains("食堂")) {
                boost(candidates, 80, "食堂消费", "早餐", "午餐", "晚餐", "夜宵");
            }
        }
        String key = TransactionStore.normalizeMerchantKey(tx.merchant, tx.sourceApp);
        int slot = TransactionStore.computeTimeSlot(calendar.getTimeInMillis());
        int bucket = TransactionStore.computeAmountBucket(tx.amountCents);
        Map<String, Integer> habitScores = new LinkedHashMap<>();
        if (store != null) for (TransactionStore.SmartHabit habit : store.querySmartHabits(key, slot, bucket)) {
            // The store returns broad OR matches. Never treat another merchant as an exact habit.
            if (!candidates.containsKey(habit.purposeTag) || habit.hitCount <= 0) continue;
            boolean exactMerchant = hasExplicitMerchant(tx.merchant, tx.sourceApp) && key.equals(habit.merchantKey);
            boolean generic = safe(habit.merchantKey).isEmpty();
            if (!exactMerchant && !generic) continue;
            if (!exactMerchant && (habit.timeSlot != slot || habit.amountBucket != bucket)) continue;
            int score = (exactMerchant ? 160 : 35)
                    + (habit.timeSlot == slot ? 35 : 0) + (habit.amountBucket == bucket ? 35 : 0)
                    + Math.min(10, habit.hitCount) * (exactMerchant ? 20 : 5);
            Integer previous = habitScores.get(habit.purposeTag);
            if (previous == null || previous < score) habitScores.put(habit.purposeTag, score);
        }
        for (Map.Entry<String, Integer> entry : habitScores.entrySet()) {
            boost(candidates, entry.getValue(), "已学习的历史习惯", entry.getKey());
        }
        List<PurposeSuggestion> result = new ArrayList<>(candidates.values());
        result.sort((a, b) -> Integer.compare(b.score, a.score));
        return new ArrayList<>(result.subList(0, Math.min(income ? 6 : 10, result.size())));
    }

    static boolean needsUserConfirmation(TransactionStore store, ParsedPayment payment, String inferredCategory) {
        if (payment == null) return true;
        String raw = safe(payment.rawText);
        if (PaymentContextStore.isBankSource(payment)
                || ClassificationRules.inferAccount(raw, payment.sourceApp).endsWith("银行")
                || containsAny(raw, "动账", "银行卡", "储蓄卡", "借记卡", "信用卡")) return true;
        if ("expense".equals(payment.type)
                && containsAny(raw + safe(payment.merchant) + safe(payment.sourceApp), "地铁", "公交", "长安通")
                && "交通".equals(inferredCategory)) return false;
        if (inferredCategory == null || inferredCategory.isEmpty() || "其它".equals(inferredCategory)
                || !hasExplicitMerchant(payment.merchant, payment.sourceApp)) return true;
        return learnedSuggestion(store, payment) == null;
    }

    static PurposeSuggestion learnedSuggestion(TransactionStore store, ParsedPayment payment) {
        if (store == null || payment == null || !hasExplicitMerchant(payment.merchant, payment.sourceApp)) return null;
        String key = TransactionStore.normalizeMerchantKey(payment.merchant, payment.sourceApp);
        int slot = TransactionStore.computeTimeSlot(payment.occurredAt);
        int bucket = TransactionStore.computeAmountBucket(payment.amountCents);
        List<PurposeSuggestion> allowed = new ArrayList<>();
        boolean income = "income".equals(payment.type) || "refund".equals(payment.type);
        for (String[] item : income ? INCOME : EXPENSE) {
            allowed.add(new PurposeSuggestion(item[0], item[1], item[2], "已学习的历史习惯", 0));
        }
        TransactionStore.SmartHabit best = null;
        long total = 0;
        for (TransactionStore.SmartHabit habit : store.querySmartHabits(key, slot, bucket)) {
            if (!key.equals(habit.merchantKey) || habit.timeSlot != slot || habit.amountBucket != bucket) continue;
            boolean valid = false;
            for (PurposeSuggestion item : allowed) {
                if (item.tag.equals(habit.purposeTag) && item.category.equals(habit.category)) valid = true;
            }
            if (!valid) continue;
            total += Math.max(0, habit.hitCount);
            if (best == null || habit.hitCount > best.hitCount) best = habit;
        }
        if (best == null || best.hitCount < 3 || best.hitCount < total * 0.75) return null;
        for (PurposeSuggestion item : allowed) if (item.tag.equals(best.purposeTag)) return item;
        return null;
    }

    static boolean hasExplicitMerchant(String merchant, String source) {
        String value = safe(merchant).trim();
        return !value.isEmpty() && !value.equals(safe(source))
                && !containsAny(value, "财付通", "微信支付", "支付宝", "银行卡", "中国银行", "动账")
                && !"微信".equals(value) && !"其它".equals(value) && !"商户".equals(value);
    }

    private static void keyword(Map<String, PurposeSuggestion> items, String text, String tag, String... words) {
        if (containsAny(text, words)) boost(items, 130, "商户或原文关键词", tag);
    }

    private static void boost(Map<String, PurposeSuggestion> items, int points, String reason, String... tags) {
        for (String tag : tags) {
            PurposeSuggestion old = items.get(tag);
            if (old != null) items.put(tag, new PurposeSuggestion(tag, old.category, old.emoji,
                    "常用用途".equals(old.reason) ? reason : old.reason + " · " + reason, old.score + points));
        }
    }

    private static boolean containsAny(String text, String... words) {
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }

    private static String safe(String value) { return value == null ? "" : value; }
}
