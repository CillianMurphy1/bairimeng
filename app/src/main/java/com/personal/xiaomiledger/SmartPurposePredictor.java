package com.personal.xiaomiledger;

import android.content.Context;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Local predictions, custom rules, high-confidence brand matching, and multi-level habit learning. */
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
            {"话费网费", "话费网费", "📱"}, {"水电煤", "水电煤", "💡"}, {"学习", "学习", "📚"},
            {"运动", "运动", "🏃"}, {"医疗", "医疗", "💊"}, {"娱乐", "娱乐", "🎮"},
            {"其它", "其它", "📝"}
    };
    private static final String[][] INCOME = {
            {"工资", "工资", "💰"}, {"生活费", "生活费", "🏠"}, {"收红包", "收红包", "🧧"},
            {"退款", "退款", "↩"}, {"外快", "外快", "✨"}, {"股票基金", "股票基金", "📈"},
            {"其它", "其它", "📝"}
    };

    private SmartPurposePredictor() {}

    static List<PurposeSuggestion> predict(TransactionStore store, Transaction tx) {
        return predict(null, store, tx);
    }

    static List<PurposeSuggestion> predict(Context context, TransactionStore store, Transaction tx) {
        Map<String, PurposeSuggestion> candidates = new LinkedHashMap<>();
        if (tx == null) return new ArrayList<>();
        boolean income = "income".equals(tx.type) || "refund".equals(tx.type);
        for (String[] item : income ? INCOME : EXPENSE) {
            candidates.put(item[0], new PurposeSuggestion(item[0], item[1], item[2], "常用用途", 5));
        }
        // 0. 用户自定义规则最优先展示
        if (context != null) {
            SmartRuleStore.CustomRule rule = SmartRuleStore.matchRule(context, tx.rawText, tx.merchant, tx.sourceApp, tx.type);
            if (rule != null) {
                String tag = rule.purposeTag.isEmpty() ? rule.category : rule.purposeTag;
                PurposeSuggestion existing = candidates.get(tag);
                String emoji = existing != null ? existing.emoji : Ui.categoryEmoji(rule.category);
                candidates.put(tag, new PurposeSuggestion(tag, rule.category, emoji, "自定义规则", 600));
            }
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
            keyword(candidates, text, "工资", "工资", "薪资", "薪水", "代发", "奖金");
            keyword(candidates, text, "生活费", "生活费", "收到转账", "转账已收款");
            keyword(candidates, text, "收红包", "红包");
            keyword(candidates, text, "退款", "退款", "退回", "退货");
            keyword(candidates, text, "股票基金", "基金", "股票", "理财", "收益", "分红", "利息");
            keyword(candidates, text, "外快", "兼职", "稿费", "外快", "报酬", "劳务");
        } else {
            keyword(candidates, text, "洗衣服", "洗衣", "u净", "企鹅洗衣", "海尔洗衣", "洗烘");
            keyword(candidates, text, "洗澡", "水控", "澡堂", "洗澡", "淋浴", "校园热水");
            keyword(candidates, text, "早餐", "早餐", "早饭", "包子", "豆浆", "煎饼");
            keyword(candidates, text, "午餐", "午餐", "午饭");
            keyword(candidates, text, "晚餐", "晚餐", "晚饭");
            keyword(candidates, text, "夜宵", "夜宵", "宵夜");
            keyword(candidates, text, "饮品", "瑞幸", "蜜雪", "星巴克", "霸王茶姬", "喜茶", "茶百道", "古茗", "库迪", "奈雪", "沪上阿姨", "奶茶", "咖啡", "饮品");
            keyword(candidates, text, "零食", "零食", "饼干", "薯片", "水果", "面包", "蛋糕");
            keyword(candidates, text, "交通", "长安通", "地铁", "公交", "滴滴", "打车", "乘车", "高德打车", "12306", "哈啰", "青桔", "停车", "高速");
            keyword(candidates, text, "外卖", "美团外卖", "饿了么", "京东外卖", "美团", "外卖");
            keyword(candidates, text, "日用品", "超市", "便利店", "罗森", "全家", "盒马", "山姆", "丰巢", "菜鸟", "顺丰", "日用品", "百货");
            keyword(candidates, text, "购物", "淘宝", "天猫", "京东", "拼多多", "闲鱼", "购物");
            keyword(candidates, text, "话费网费", "话费", "中国移动", "中国联通", "中国电信", "宽带", "网费");
            keyword(candidates, text, "水电煤", "电费", "水费", "燃气", "国家电网");
            keyword(candidates, text, "学习", "图书", "打印", "复印", "文印", "课程", "报名费", "文具");
            keyword(candidates, text, "运动", "健身", "羽毛球", "游泳", "球馆", "乐刻");
            keyword(candidates, text, "医疗", "医院", "药店", "药房", "门诊", "医药", "体检");
            keyword(candidates, text, "娱乐", "电影", "游戏", "影院", "音乐", "ktv", "steam", "会员", "哔哩哔哩", "网易云");
            if (text.contains("食堂") || containsAny(text, "麦当劳", "肯德基", "汉堡王", "老乡鸡", "沙县", "拉面")) {
                boost(candidates, 80, "餐饮场景", "早餐", "午餐", "晚餐", "夜宵");
            }
        }

        String key = TransactionStore.normalizeMerchantKey(tx.merchant, tx.sourceApp);
        int slot = TransactionStore.computeTimeSlot(calendar.getTimeInMillis());
        int bucket = TransactionStore.computeAmountBucket(tx.amountCents);
        Map<String, Integer> habitScores = new LinkedHashMap<>();
        if (store != null) {
            for (TransactionStore.SmartHabit habit : store.querySmartHabits(key, slot, bucket)) {
                if (habit.hitCount <= 0 || safe(habit.purposeTag).isEmpty() || safe(habit.category).isEmpty()) continue;
                if (!isCompatibleHabitType(habit, income)) continue;
                boolean exactMerchant = hasExplicitMerchant(tx.merchant, tx.sourceApp) && key.equals(habit.merchantKey);
                boolean generic = safe(habit.merchantKey).isEmpty();
                if (!exactMerchant && !generic) continue;
                if (!exactMerchant && (habit.timeSlot != slot || habit.amountBucket != bucket)) continue;
                if (!candidates.containsKey(habit.purposeTag)) {
                    if (!exactMerchant) continue;
                    candidates.put(habit.purposeTag, new PurposeSuggestion(
                            habit.purposeTag, habit.category, Ui.categoryEmoji(habit.category), "已学习的历史习惯", 10));
                }
                int score = (exactMerchant ? 180 : 35)
                        + (habit.timeSlot == slot ? 35 : 0) + (habit.amountBucket == bucket ? 35 : 0)
                        + Math.min(10, habit.hitCount) * (exactMerchant ? 22 : 5);
                Integer previous = habitScores.get(habit.purposeTag);
                if (previous == null || previous < score) habitScores.put(habit.purposeTag, score);
            }
        }
        for (Map.Entry<String, Integer> entry : habitScores.entrySet()) {
            boost(candidates, entry.getValue(), "已学习的历史习惯", entry.getKey());
        }
        List<PurposeSuggestion> result = new ArrayList<>(candidates.values());
        result.sort((a, b) -> Integer.compare(b.score, a.score));
        return new ArrayList<>(result.subList(0, Math.min(income ? 6 : 12, result.size())));
    }

    static boolean needsUserConfirmation(TransactionStore store, ParsedPayment payment, String inferredCategory) {
        return needsUserConfirmation(null, store, payment, inferredCategory);
    }

    static boolean needsUserConfirmation(Context context, TransactionStore store, ParsedPayment payment, String inferredCategory) {
        if (payment == null) return true;
        return highConfidenceSuggestion(context, store, payment, inferredCategory) == null;
    }

    /**
     * 高置信自动归类引擎：
     * 0. 用户自定义规则（autoConfirm=true）
     * 1. 已学习商户习惯（精确时段/金额 >=2 次，或跨时段同商户 >=2 次且一致率 >=80%）
     * 2. 明确退款
     * 3. 高置信无歧义品牌/生活场景（地铁/公交/打车/饮品连锁/外卖食堂/校园洗浴/话费水电）
     * 模糊银行卡盲扣（无商户名且无场景特征）依然保留待确认弹窗。
     */
    static PurposeSuggestion highConfidenceSuggestion(Context context, TransactionStore store,
                                                      ParsedPayment payment, String inferredCategory) {
        if (payment == null) return null;
        String raw = safe(payment.rawText);

        // 0. 自定义规则（即使银行卡扣款，只要命中用户规则即可免确认）
        if (context != null) {
            SmartRuleStore.CustomRule rule = SmartRuleStore.matchRule(
                    context, raw, payment.merchant, payment.sourceApp, payment.type);
            if (rule != null && rule.autoConfirm) {
                String tag = rule.purposeTag.isEmpty() ? rule.category : rule.purposeTag;
                return new PurposeSuggestion(tag, rule.category, Ui.categoryEmoji(rule.category), "自定义规则", 600);
            }
        }

        // 1. 明确退款自动归入退款（由 AutoSaveManager 进一步关联原消费分类）
        if ("refund".equals(payment.type)) {
            return new PurposeSuggestion("退款", "退款", "↩", "明确退款", 500);
        }

        // 2. 已学习的商户习惯（支持银行卡已融合出商户的场景！）
        PurposeSuggestion learned = learnedSuggestion(store, payment);
        if (learned != null) {
            return learned;
        }

        // 3. 高置信无歧义生活场景（支出）
        if ("expense".equals(payment.type)) {
            String combined = (safe(payment.merchant) + " " + raw + " " + safe(payment.sourceApp)).toLowerCase(Locale.CHINA);
            if (containsAny(combined, "地铁", "公交", "长安通", "互联互通卡", "共享单车", "哈啰", "青桔",
                    "滴滴出行", "滴滴", "高德打车", "t3出行", "曹操出行", "花小猪", "12306", "停车费", "高速etc")) {
                return new PurposeSuggestion("交通", "交通", "🚌", "出行场景", 420);
            }
            if (containsAny(combined, "瑞幸", "星巴克", "蜜雪冰城", "霸王茶姬", "喜茶", "茶百道", "古茗",
                    "库迪", "奈雪", "沪上阿姨", "一点点", "茶颜悦色", "书亦烧仙草")) {
                return new PurposeSuggestion("饮品", "零食", "🥤", "饮品品牌", 400);
            }
            if (containsAny(combined, "u净", "企鹅洗衣", "海尔洗衣", "洗烘", "洗衣机")) {
                return new PurposeSuggestion("洗衣服", "日用品", "🧺", "洗衣场景", 400);
            }
            if (containsAny(combined, "水控", "澡堂", "校园热水", "淋浴")) {
                return new PurposeSuggestion("洗澡", "日用品", "🚿", "洗浴场景", 400);
            }
            if (containsAny(combined, "美团外卖", "饿了么", "京东外卖", "麦当劳", "肯德基", "汉堡王", "塔斯汀",
                    "必胜客", "海底捞", "老乡鸡", "萨莉亚", "米村拌饭", "食堂")) {
                String mealTag = mealTagForTime(payment.occurredAt, containsAny(combined, "外卖", "饿了么"));
                return new PurposeSuggestion(mealTag, "三餐", Ui.categoryEmoji(mealTag), "餐饮时段", 390);
            }
            if (containsAny(combined, "中国移动话费", "中国联通话费", "中国电信话费", "话费充值", "充话费", "手机充值", "宽带缴费")) {
                return new PurposeSuggestion("话费网费", "话费网费", "📱", "通讯缴费", 390);
            }
            if (containsAny(combined, "国家电网", "南方电网", "电费充值", "缴电费", "缴水费", "燃气费")) {
                return new PurposeSuggestion("水电煤", "水电煤", "💡", "水电缴费", 390);
            }
        }

        // 4. 明确工资/红包收入
        if ("income".equals(payment.type)) {
            String combined = (safe(payment.merchant) + " " + raw).toLowerCase(Locale.CHINA);
            if (containsAny(combined, "代发工资", "工资入账", "薪资入账", "发工资")) {
                return new PurposeSuggestion("工资", "工资", "💰", "工资入账", 400);
            }
            if (containsAny(combined, "红包已到账", "微信红包已到账", "收到红包")) {
                return new PurposeSuggestion("收红包", "收红包", "🧧", "收红包", 380);
            }
        }

        // 盲银行扣款或未知商户保持待确认，交由用户点选一次后即可学习
        return null;
    }

    static String mealTagForTime(long occurredAt, boolean delivery) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(occurredAt > 0 ? occurredAt : System.currentTimeMillis());
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        if (hour >= 5 && hour < 10) return "早餐";
        if (hour >= 10 && hour < 14) return "午餐";
        if (hour >= 17 && hour < 21) return "晚餐";
        if (hour >= 21 || hour < 5) return "夜宵";
        return delivery ? "外卖" : "三餐";
    }

    static PurposeSuggestion learnedSuggestion(TransactionStore store, ParsedPayment payment) {
        if (store == null || payment == null || !hasExplicitMerchant(payment.merchant, payment.sourceApp)) return null;
        String key = TransactionStore.normalizeMerchantKey(payment.merchant, payment.sourceApp);
        if (key.isEmpty()) return null;
        long when = payment.occurredAt > 0 ? payment.occurredAt : System.currentTimeMillis();
        int slot = TransactionStore.computeTimeSlot(when);
        int bucket = TransactionStore.computeAmountBucket(payment.amountCents);
        boolean income = "income".equals(payment.type) || "refund".equals(payment.type);

        // 1. 精确 (merchantKey, timeSlot, amountBucket)：命中 >= 2 且一致率 >= 75%
        List<TransactionStore.SmartHabit> merchantHabits = store.queryMerchantHabits(key);
        TransactionStore.SmartHabit bestExact = null;
        long totalExact = 0;
        for (TransactionStore.SmartHabit habit : merchantHabits) {
            if (!isCompatibleHabitType(habit, income)) continue;
            if (habit.timeSlot == slot && habit.amountBucket == bucket) {
                totalExact += Math.max(0, habit.hitCount);
                if (bestExact == null || habit.hitCount > bestExact.hitCount) bestExact = habit;
            }
        }
        if (bestExact != null && bestExact.hitCount >= 2 && bestExact.hitCount >= totalExact * 0.75) {
            return suggestionFromHabit(bestExact, "已学习习惯");
        }

        // 2. 跨时段/跨金额商户级聚合：同一商户累计 >= 2 次且主标签一致率 >= 80%
        Map<String, Long> tagHits = new LinkedHashMap<>();
        Map<String, TransactionStore.SmartHabit> sampleByKey = new LinkedHashMap<>();
        long totalMerchant = 0;
        for (TransactionStore.SmartHabit habit : merchantHabits) {
            if (!isCompatibleHabitType(habit, income) || habit.hitCount <= 0) continue;
            String pair = habit.category + "|" + habit.purposeTag;
            long prev = tagHits.containsKey(pair) ? tagHits.get(pair) : 0L;
            tagHits.put(pair, prev + habit.hitCount);
            if (!sampleByKey.containsKey(pair)) sampleByKey.put(pair, habit);
            totalMerchant += habit.hitCount;
        }
        String bestPair = null;
        long bestHits = 0;
        for (Map.Entry<String, Long> entry : tagHits.entrySet()) {
            if (entry.getValue() > bestHits) {
                bestHits = entry.getValue();
                bestPair = entry.getKey();
            }
        }
        if (bestPair != null && totalMerchant >= 2 && bestHits >= totalMerchant * 0.80) {
            return suggestionFromHabit(sampleByKey.get(bestPair), "商户习惯");
        }
        return null;
    }

    private static boolean isCompatibleHabitType(TransactionStore.SmartHabit habit, boolean income) {
        if (habit == null || safe(habit.category).isEmpty() || safe(habit.purposeTag).isEmpty()) return false;
        boolean incomeHabit = isIncomeCategoryOrTag(habit.category, habit.purposeTag);
        return income ? (incomeHabit || "其它".equals(habit.category)) : !incomeHabit;
    }

    private static boolean isIncomeCategoryOrTag(String category, String tag) {
        return "工资".equals(category) || "生活费".equals(category) || "收红包".equals(category)
                || "外快".equals(category) || "股票基金".equals(category)
                || TransactionStore.GOLD_PROFIT_CATEGORY.equals(category) || "退款".equals(category)
                || "工资".equals(tag) || "生活费".equals(tag) || "收红包".equals(tag)
                || "外快".equals(tag) || "退款".equals(tag)
                || "卖金收益".equals(tag) || "卖金亏损".equals(tag);
    }

    private static PurposeSuggestion suggestionFromHabit(TransactionStore.SmartHabit habit, String reason) {
        String tag = habit.purposeTag;
        String cat = habit.category;
        String emoji = Ui.categoryEmoji(tag);
        if ("🏷️".equals(emoji)) emoji = Ui.categoryEmoji(cat);
        return new PurposeSuggestion(tag, cat, emoji, reason, 450);
    }

    static boolean hasExplicitMerchant(String merchant, String source) {
        String value = safe(merchant).trim();
        return !value.isEmpty() && !value.equals(safe(source))
                && !value.endsWith("银行")
                && !containsAny(value, "财付通", "微信支付", "支付宝", "银行卡", "中国银行", "交通银行",
                "招商银行", "浙商银行", "工商银行", "农业银行", "建设银行", "邮储银行", "动账", "银联", "云闪付")
                && !"微信".equals(value) && !"其它".equals(value) && !"商户".equals(value) && !"快捷支付".equals(value);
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
