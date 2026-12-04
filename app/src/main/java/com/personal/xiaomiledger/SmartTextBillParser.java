package com.personal.xiaomiledger;

import android.content.Context;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 本地一句话自然语言 & 剪贴板账单解析器（纯本地规则，零网络依赖）。
 * 支持示例：
 * - "中午招行吃麦当劳 32.5"
 * - "昨晚微信零钱打车 18元"
 * - "前天中行发工资 8500"
 * - "交行转招行 2000"
 * - "淘宝退款 68.8 支付宝"
 * - 直接粘贴的银行短信 / 微信 / 支付宝付款文本
 */
final class SmartTextBillParser {
    private static final Pattern NUMBER_PATTERN = Pattern.compile(
            "(?:人民币|RMB|CNY|￥|¥)?\\s*([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.([0-9]{1,2}))?(?![0-9,.])\\s*元?");
    private static final Pattern TRANSFER_PATTERN = Pattern.compile(
            "(?:从)?([^\\s,，。0-9]{2,12}?)(?:转给|转到|转至|提现到|提现至|充值到|充值至|充值|转)([^\\s,，。0-9]{2,12})");

    static final class ParsedBill {
        String type = "expense"; // expense | income | transfer | refund
        long amountCents;
        String accountName = "未确认账户";
        String targetAccountName = "";
        String category = "其它";
        String confirmTag = "";
        String merchant = "";
        String note = "";
        long occurredAt;
        boolean valid;
    }

    private SmartTextBillParser() {
    }

    static ParsedBill parse(Context context, TransactionStore store, String input, long nowMs) {
        ParsedBill bill = new ParsedBill();
        long now = nowMs > 0 ? nowMs : System.currentTimeMillis();
        bill.occurredAt = now;
        if (input == null) return bill;
        String text = input.replace('\n', ' ').replaceAll("\\s+", " ").trim();
        if (text.isEmpty()) return bill;
        bill.note = text;

        // 1. 若粘贴的是完整银行短信或微信/支付宝通知文本，优先尝试通知解析器
        String probePkg = "com.android.mms";
        if (text.contains("微信支付") || text.contains("微信红包")) {
            probePkg = "com.tencent.mm";
        } else if (text.contains("支付宝") && containsAny(text, "支付成功", "付款成功", "付款给", "交易成功", "退款到账")) {
            probePkg = "com.eg.android.AlipayGphone";
        }
        ParsedPayment smsPayment = PaymentParser.parseRawText(probePkg, text, now);
        if (smsPayment != null && smsPayment.amountCents > 0) {
            bill.type = smsPayment.type;
            bill.amountCents = smsPayment.amountCents;
            bill.accountName = store != null
                    ? store.inferAccount(smsPayment.rawText, smsPayment.sourceApp)
                    : ClassificationRules.inferAccount(smsPayment.rawText, smsPayment.sourceApp);
            bill.merchant = smsPayment.merchant == null ? "" : smsPayment.merchant;
            bill.category = ClassificationRules.inferCategory(text, smsPayment.sourceApp, bill.merchant, bill.type);
            applyCustomRuleAndMealTag(context, bill, text);
            bill.valid = true;
            return bill;
        }

        // 2. 解析相对时间（今天/昨天/前天 + 早上/中午/下午/晚上）
        bill.occurredAt = resolveTime(text, now);

        // 3. 解析金额（跳过日期/尾号数字）
        Long cents = extractNaturalAmount(text);
        if (cents == null || cents <= 0) {
            return bill;
        }
        bill.amountCents = cents;

        List<String> cashAccounts = store != null ? store.cashAccountNames(false) : defaultCashAccounts();

        // 4. 检查转账句式（如 "交行转招行 2000" / "微信零钱提现到招商银行 500"）
        Matcher transferMatcher = TRANSFER_PATTERN.matcher(text);
        if (transferMatcher.find()) {
            String from = matchAccountAlias(transferMatcher.group(1), cashAccounts);
            String to = matchAccountAlias(transferMatcher.group(2), cashAccounts);
            if (from != null && to != null && !from.equals(to)) {
                bill.type = "transfer";
                bill.accountName = from;
                bill.targetAccountName = to;
                bill.category = "转账";
                bill.confirmTag = "转账";
                bill.merchant = to;
                bill.valid = true;
                return bill;
            }
        }

        // 5. 解析收支类型
        if (containsAny(text, "退款", "退回", "退货")) {
            bill.type = "refund";
        } else if (containsAny(text, "收到", "收入", "入账", "到账", "工资", "薪资", "发薪", "奖金",
                "生活费", "报销", "收红包", "外快", "兼职", "稿费", "分红", "收益")) {
            bill.type = "income";
        } else {
            bill.type = "expense";
        }

        // 6. 解析账户
        String matchedAcc = matchAccountAlias(text, cashAccounts);
        if (matchedAcc != null) {
            bill.accountName = matchedAcc;
        } else if (store != null) {
            String inferred = store.inferAccount(text, "");
            if (!"未确认账户".equals(inferred)) {
                bill.accountName = inferred;
            } else if (!cashAccounts.isEmpty()) {
                bill.accountName = cashAccounts.get(0);
            }
        }

        // 7. 提取精简商户/描述 & 智能分类
        bill.merchant = extractMerchantSnippet(text);
        bill.category = ClassificationRules.inferCategory(text, "", bill.merchant, bill.type);
        applyCustomRuleAndMealTag(context, bill, text);
        bill.valid = true;
        return bill;
    }

    private static void applyCustomRuleAndMealTag(Context context, ParsedBill bill, String text) {
        if (context != null) {
            SmartRuleStore.CustomRule rule = SmartRuleStore.matchRule(context, text, bill.merchant, "", bill.type);
            if (rule != null) {
                bill.category = rule.category;
                bill.confirmTag = rule.purposeTag.isEmpty() ? rule.category : rule.purposeTag;
                return;
            }
        }
        if ("refund".equals(bill.type)) {
            bill.category = "退款";
            bill.confirmTag = "退款";
        } else if ("三餐".equals(bill.category)) {
            bill.confirmTag = SmartPurposePredictor.mealTagForTime(bill.occurredAt, text.contains("外卖"));
        } else {
            bill.confirmTag = bill.category;
        }
    }

    private static Long extractNaturalAmount(String text) {
        Long preferred = PaymentParser.findPreferredAmount(text);
        if (preferred != null && preferred > 0) return preferred;
        // 无“元/¥”后缀时，优先取最后一个不被日期/时间/尾号修饰的数字
        Matcher m = NUMBER_PATTERN.matcher(text);
        Long best = null;
        while (m.find()) {
            int start = m.start(1);
            int end = m.end(2) >= 0 ? m.end(2) : m.end(1);
            String before = text.substring(Math.max(0, start - 6), start);
            String after = text.substring(end, Math.min(text.length(), end + 3));
            if (containsAny(before, "尾号", "卡号", "单号", "第", "余额")
                    || after.startsWith("年") || after.startsWith("月") || after.startsWith("日")
                    || after.startsWith("号") || after.startsWith("点") || after.startsWith("时")
                    || after.startsWith("分") || after.startsWith(":") || after.startsWith("：")
                    || after.startsWith("克") || after.startsWith("g") || after.startsWith("%")) {
                continue;
            }
            String integer = m.group(1).replace(",", "");
            String frac = m.group(2);
            Long parsed = TransactionStore.parseYuanToCents(frac == null ? integer : (integer + "." + frac));
            if (parsed != null && parsed > 0) {
                best = parsed;
            }
        }
        return best;
    }

    private static long resolveTime(String text, long nowMs) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        boolean dateShifted = false;
        if (containsAny(text, "前天")) {
            cal.add(Calendar.DAY_OF_MONTH, -2);
            dateShifted = true;
        } else if (containsAny(text, "昨天", "昨晚", "昨早", "昨午")) {
            cal.add(Calendar.DAY_OF_MONTH, -1);
            dateShifted = true;
        }
        if (containsAny(text, "早上", "早晨", "早饭", "早餐", "昨早")) {
            cal.set(Calendar.HOUR_OF_DAY, 8);
            cal.set(Calendar.MINUTE, 30);
        } else if (containsAny(text, "中午", "午饭", "午餐", "昨午")) {
            cal.set(Calendar.HOUR_OF_DAY, 12);
            cal.set(Calendar.MINUTE, 15);
        } else if (containsAny(text, "下午", "下午茶")) {
            cal.set(Calendar.HOUR_OF_DAY, 15);
            cal.set(Calendar.MINUTE, 30);
        } else if (containsAny(text, "晚上", "昨晚", "晚饭", "晚餐")) {
            cal.set(Calendar.HOUR_OF_DAY, 19);
            cal.set(Calendar.MINUTE, 0);
        } else if (containsAny(text, "夜宵", "宵夜", "半夜")) {
            cal.set(Calendar.HOUR_OF_DAY, 22);
            cal.set(Calendar.MINUTE, 30);
        } else if (dateShifted) {
            cal.set(Calendar.HOUR_OF_DAY, 12);
            cal.set(Calendar.MINUTE, 0);
        }
        return cal.getTimeInMillis();
    }

    private static String matchAccountAlias(String text, List<String> cashAccounts) {
        if (text == null || text.isEmpty()) return null;
        String lower = text.toLowerCase(Locale.CHINA);
        // 精确匹配用户已有账户名（长名称优先）
        String best = null;
        for (String acc : cashAccounts) {
            if (acc != null && !acc.isEmpty() && lower.contains(acc.toLowerCase(Locale.CHINA))) {
                if (best == null || acc.length() > best.length()) best = acc;
            }
        }
        if (best != null) return best;
        // 常见口语简称
        if (containsAny(lower, "招行", "招商")) return pickExistingOrDefault("招商银行", cashAccounts);
        if (containsAny(lower, "中行", "中国银行")) return pickExistingOrDefault("中国银行", cashAccounts);
        if (containsAny(lower, "交行", "交通银行")) return pickExistingOrDefault("交通银行", cashAccounts);
        if (containsAny(lower, "浙商")) return pickExistingOrDefault("浙商银行", cashAccounts);
        if (containsAny(lower, "长安通", "交通卡", "地铁卡")) return pickExistingOrDefault("长安通互联互通卡", cashAccounts);
        if (containsAny(lower, "微信", "零钱")) return pickExistingOrDefault("微信零钱", cashAccounts);
        if (containsAny(lower, "支付宝", "余额宝", "花呗")) return pickExistingOrDefault("支付宝余额", cashAccounts);
        if (containsAny(lower, "京东金融")) return pickExistingOrDefault("京东金融", cashAccounts);
        return null;
    }

    private static String pickExistingOrDefault(String preferred, List<String> cashAccounts) {
        for (String acc : cashAccounts) {
            if (preferred.equals(acc)) return acc;
        }
        return preferred;
    }

    private static String extractMerchantSnippet(String text) {
        String cleaned = text
                .replaceAll("(?:人民币|RMB|CNY|￥|¥)?\\s*(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.[0-9]{1,2})?\\s*元?", " ")
                .replaceAll("(?:今天|昨天|前天|昨晚|昨早|昨午|早上|早晨|中午|下午|晚上|刚刚|刚才)", " ")
                .replaceAll("(?:中国银行|招商银行|交通银行|浙商银行|中行|招行|交行|浙商|微信零钱|微信|支付宝余额|支付宝|余额宝|长安通互联互通卡|长安通|京东金融)", " ")
                .replaceAll("(?:花了|消费了|支付了|付了|买了|吃了|用了|收到|收入|支出|入账|到账|元|块钱|块)", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (cleaned.length() > 24) cleaned = cleaned.substring(0, 24);
        return cleaned;
    }

    private static List<String> defaultCashAccounts() {
        ArrayList<String> list = new ArrayList<>();
        list.add("微信零钱");
        list.add("支付宝余额");
        list.add("招商银行");
        list.add("中国银行");
        list.add("交通银行");
        list.add("浙商银行");
        list.add("长安通互联互通卡");
        return list;
    }

    private static boolean containsAny(String text, String... words) {
        if (text == null || text.isEmpty()) return false;
        for (String w : words) {
            if (text.contains(w)) return true;
        }
        return false;
    }
}
