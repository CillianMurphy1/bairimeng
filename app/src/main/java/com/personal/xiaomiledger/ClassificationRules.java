package com.personal.xiaomiledger;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ClassificationRules {
    private static final String[][] BANK_ALIASES = {
            {"招商银行", "招商银行", "招行"},
            {"中国银行", "中国银行", "中行"},
            {"交通银行", "交通银行", "交行"},
            {"浙商银行", "浙商银行", "浙商"},
            {"工商银行", "工商银行", "工行"},
            {"农业银行", "农业银行", "农行"},
            {"建设银行", "建设银行", "建行"},
            {"邮储银行", "邮储银行", "邮政储蓄", "邮储"},
            {"中信银行", "中信银行", "中信储蓄卡", "中信信用卡", "中信借记卡"},
            {"浦发银行", "浦发银行", "浦发储蓄卡", "浦发信用卡", "浦发借记卡"},
            {"平安银行", "平安银行", "平安储蓄卡", "平安信用卡", "平安借记卡"},
            {"兴业银行", "兴业银行", "兴业储蓄卡", "兴业信用卡", "兴业借记卡"},
            {"民生银行", "民生银行", "民生储蓄卡", "民生信用卡", "民生借记卡"},
            {"光大银行", "光大银行", "光大储蓄卡", "光大信用卡", "光大借记卡"},
            {"广发银行", "广发银行", "广发储蓄卡", "广发信用卡", "广发借记卡"},
            {"华夏银行", "华夏银行", "华夏储蓄卡", "华夏信用卡", "华夏借记卡"},
            {"北京银行", "北京银行"},
            {"上海银行", "上海银行"},
            {"宁波银行", "宁波银行"},
            {"杭州银行", "杭州银行"},
            {"江苏银行", "江苏银行"}
    };

    private static final Pattern PAYMENT_METHOD_FIELD = Pattern.compile(
            "(?:支付方式|付款方式|扣款方式|支付账户|扣款账户|付款账户|支付渠道|资金来源|转出至|转出到|提现至|提现到|到账银行|到账账户|收款银行|收款账户|退回至|退回账户|退款去向)[:：\\s]+([^\\n]{1,48})");
    private static final Pattern CARD_BANK_FIELD = Pattern.compile(
            "(?:卡号|付款卡|扣款卡|支付卡|交易卡)[:：\\s]+([^\\n]{1,48})");
    private static final Pattern PAYMENT_METHOD_STOP = Pattern.compile(
            "(?:收款方|商户名称|商户|商家|店铺|商品|交易时间|支付时间|付款时间|交易单号|商户单号|订单号|当前状态|账单分类|"
                    + "完成|查看订单|查看详情|实付|支付金额|付款金额|优惠|零钱通收益|体验零钱通|开通零钱通|开启零钱通|余额宝收益|立减|满减|¥|￥)");
    private static final Pattern ACCOUNT_NOISE_PATTERN = Pattern.compile(
            "(?:微信零钱(?:余额)?不足|零钱(?:余额)?不足|支付宝余额不足|余额不足|"
                    + "(?:开通|开启|体验|转入|了解|升级|使用)?零钱通(?:收益|体验金|年化|享|立减|优惠|活动|红包|七日年化)[^\\s，,。；;]{0,16}|"
                    + "(?:开通|开启|体验|了解)零钱通|"
                    + "(?:开通|开启|体验|转入|了解)?余额宝(?:收益|体验金|年化|享|立减|优惠|活动|红包)[^\\s，,。；;]{0,16}|"
                    + "(?:开通|开启|体验|了解)余额宝|"
                    + "(?:绑定|开通|使用|新办)?(?:[\\u4e00-\\u9fa5]{2,6}银行|招行|中行|交行|工行|农行|建行)(?:储蓄卡|借记卡|信用卡|银行卡|卡)?(?:支付|付款)?(?:立减|满减|随机减|最高减|优惠|享)[^\\s，,。；;]{0,12})");

    private ClassificationRules() {
    }

    static String inferCategory(String rawText, String sourceApp, String merchant, String type) {
        String text = normalize((rawText == null ? "" : rawText) + " "
                + (sourceApp == null ? "" : sourceApp) + " "
                + (merchant == null ? "" : merchant));
        if ("refund".equals(type)) {
            return "退款";
        }
        if ("income".equals(type)) {
            if (containsAny(text, "退款", "退回")) return "其它";
            if (containsAny(text, "工资", "薪资", "薪水", "工资卡", "代发", "奖金", "年终奖", "补贴")) return "工资";
            if (containsAny(text, "红包")) return "收红包";
            if (containsAny(text, "收到转账", "转账已收款", "转账收款", "生活费")) return "生活费";
            if (containsAny(text, "基金", "股票", "理财", "收益", "分红", "股息", "利息", "结息")) return "股票基金";
            if (containsAny(text, "兼职", "外快", "稿费", "报酬", "劳务", "返佣", "奖励")) return "外快";
            return "其它";
        }

        if (containsAny(text, "洗衣", "u净", "企鹅洗衣", "海尔洗衣", "洗烘", "丰巢", "洗澡", "澡堂", "水控", "淋浴", "校园热水")) {
            return "日用品";
        }
        if (containsAny(text, "瑞幸", "星巴克", "库迪", "manner", "蜜雪冰城", "蜜雪", "霸王茶姬", "喜茶",
                "茶百道", "古茗", "奈雪", "沪上阿姨", "一点点", "茶颜悦色", "书亦", "coco",
                "奶茶", "咖啡", "饮品", "果茶", "零食", "饼干", "薯片", "水果", "烘焙", "面包", "蛋糕", "好利来", "鲍师傅")) {
            return "零食";
        }
        if (containsAny(text, "美团外卖", "饿了么", "京东外卖", "美团", "外卖",
                "麦当劳", "肯德基", "汉堡王", "塔斯汀", "必胜客", "华莱士", "海底捞", "萨莉亚",
                "老乡鸡", "乡村基", "大米先生", "米村拌饭", "沙县", "兰州拉面", "麻辣烫", "杨国福", "张亮",
                "紫燕", "绝味", "食堂", "早饭", "早餐", "午饭", "午餐", "晚饭", "晚餐", "夜宵", "宵夜",
                "饭", "餐", "小吃", "面馆", "粉", "粥", "火锅", "烧烤", "烤肉", "饺子", "煎饼", "包子")) {
            return "三餐";
        }
        if (containsAny(text, "长安通", "互联互通卡", "地铁", "公交", "滴滴", "花小猪", "t3出行", "曹操出行",
                "高德打车", "打车", "出租车", "网约车", "哈啰", "青桔", "美团单车", "共享单车", "12306",
                "铁路", "高铁", "动车", "火车票", "停车", "高速", "etc", "乘车")) {
            return "交通";
        }
        if (containsAny(text, "中石化", "中石油", "壳牌", "加油", "充电桩", "特来电", "星星充电", "洗车", "4s店")) {
            return "汽车/加油";
        }
        if (containsAny(text, "水费", "电费", "燃气", "煤气", "国家电网", "南方电网", "供暖", "暖气费", "水务")) {
            return "水电煤";
        }
        if (containsAny(text, "话费", "中国移动", "中国联通", "中国电信", "移动", "联通", "电信", "宽带", "流量", "网费")) {
            return "话费网费";
        }
        if (containsAny(text, "医院", "药房", "药店", "大药房", "益丰", "老百姓", "一心堂", "美团买药", "京东健康",
                "门诊", "挂号", "医保", "体检", "牙科", "口腔", "医药")) {
            return "医疗";
        }
        if (containsAny(text, "健身", "乐刻", "keep", "羽毛球", "游泳", "球馆", "篮球", "乒乓", "健身房", "运动")) {
            return "运动";
        }
        if (containsAny(text, "书店", "图书", "课程", "培训", "考试", "报名费", "文印", "打印", "复印", "文具", "知网", "学习")) {
            return "学习";
        }
        if (containsAny(text, "电影", "影院", "猫眼", "淘票票", "游戏", "steam", "会员", "vip", "音乐",
                "网易云", "qq音乐", "哔哩哔哩", "b站", "爱奇艺", "腾讯视频", "优酷", "芒果tv",
                "百度网盘", "夸克", "wps", "icloud", "ktv", "剧本杀", "密室", "网吧", "演出", "演唱会")) {
            return "娱乐";
        }
        if (containsAny(text, "房租", "物业", "自如", "链家", "贝壳", "住房", "住宿", "租金")) {
            return "住房";
        }
        if (containsAny(text, "酒店", "机票", "携程", "去哪儿", "飞猪", "同程", "亚朵", "华住", "全季", "汉庭", "如家", "旅行", "景区", "门票")) {
            return "旅行";
        }
        if (containsAny(text, "优衣库", "zara", "耐克", "阿迪", "迪卡侬", "衣服", "服饰", "鞋", "外套", "裤子")) {
            return "衣服";
        }
        if (containsAny(text, "丝芙兰", "屈臣氏", "护肤", "化妆品", "口红", "美妆", "理发", "美发", "剪发")) {
            return "美妆";
        }
        if (containsAny(text, "苹果", "apple", "小米之家", "华为", "京东数码", "耳机", "键盘", "鼠标", "手机", "电脑", "数码")) {
            return "电器数码";
        }
        if (containsAny(text, "宠物", "猫粮", "狗粮", "宠物医院")) {
            return "宠物";
        }
        if (containsAny(text, "顺丰", "菜鸟", "中通", "圆通", "韵达", "申通", "京东快递", "快递",
                "罗森", "全家", "7-11", "美宜佳", "盒马", "山姆", "永辉", "沃尔玛", "大润发", "名创优品", "胖东来",
                "淘宝", "天猫", "京东", "拼多多", "闲鱼", "超市", "便利店", "闪送", "日用品", "百货")) {
            return "日用品";
        }
        if (containsAny(text, "红包")) {
            return "发红包";
        }
        return "其它";
    }

    static String inferAccount(String rawText, String sourceApp) {
        // 银行/交通卡 App 的来源账户优先于正文里可能出现的对手方银行名（例如“中行转往招行”）
        String src = normalize(sourceApp);
        String srcBank = matchBankFromSource(src);
        if (srcBank != null) return srcBank;
        if (containsAny(src, "长安通互联互通卡", "长安通", "互联互通卡")) return "长安通互联互通卡";

        String raw = rawText == null ? "" : rawText;
        String methodField = extractPaymentMethodText(raw);
        if (!methodField.isEmpty()) {
            String fromMethod = inferAccountFromFragment(normalize(methodField), src, true);
            if (fromMethod != null) {
                return fromMethod;
            }
        }
        // 云闪付/银行详情页常见「卡号 中国银行银联储蓄卡[0722]」：命中具体银行名时优先返回，避免被页底广告银行干扰
        Matcher cardMatcher = CARD_BANK_FIELD.matcher(raw);
        if (cardMatcher.find()) {
            String slice = PAYMENT_METHOD_STOP.split(cardMatcher.group(1), 2)[0];
            String cardBank = matchBankInText(normalize(stripAccountNoise(slice)));
            if (cardBank != null) {
                return cardBank;
            }
        }

        String cleanedRaw = normalize(stripAccountNoise(raw));
        String combined = cleanedRaw + (src.isEmpty() ? "" : (" " + src));
        String fromCleaned = inferAccountFromFragment(combined, src, false);
        if (fromCleaned != null) {
            return fromCleaned;
        }
        return "未确认账户";
    }

    private static String inferAccountFromFragment(String text, String normalizedSource, boolean explicitMethodField) {
        if (text == null || text.isEmpty()) return null;
        String bank = matchBankInText(text);
        if (bank != null) return bank;
        if (containsAny(text, "长安通互联互通卡", "长安通", "互联互通卡")) return "长安通互联互通卡";
        boolean walletSource = containsAny(normalizedSource, "微信", "支付宝");
        if (containsAny(text, "银行", "银行卡", "储蓄卡", "信用卡", "借记卡")
                || ((explicitMethodField || walletSource) && containsAny(text, "尾号", "卡("))) {
            return "未确认账户";
        }
        if (explicitMethodField) {
            if (containsAny(text, "微信零钱", "零钱通", "零钱")) {
                return "微信零钱";
            }
            if (containsAny(text, "支付宝余额", "余额宝", "余额")) {
                return "支付宝余额";
            }
        } else {
            if (containsAny(text,
                    "微信零钱", "零钱支付", "零钱付款", "零钱扣款", "使用零钱", "从零钱",
                    "零钱通支付", "零钱通付款", "零钱通扣款", "使用零钱通", "从零钱通",
                    "退回零钱", "退回至零钱", "退回到零钱", "退还零钱", "退还至零钱", "退还到零钱", "已退还零钱",
                    "退回零钱通", "退还零钱通", "退还至零钱通", "存入零钱", "已存入零钱", "资金已存入零钱",
                    "到账零钱", "收款到零钱", "零钱入账", "零钱提现", "零钱充值", "转入零钱")) {
                return "微信零钱";
            }
            if (containsAny(text,
                    "支付宝余额", "余额宝支付", "余额宝付款", "余额宝扣款", "使用余额宝",
                    "余额支付", "余额付款", "余额扣款", "退回余额", "退回余额宝",
                    "转入余额", "转入余额宝", "余额宝转入", "存入余额宝", "充值余额宝",
                    "余额宝转出", "余额提现", "余额宝提现")
                    || (text.contains("余额宝") && containsAny(text,
                    "转入成功", "成功转入", "已转入", "转出成功", "成功转出", "存入成功"))
                    || (containsAny(normalizedSource, "支付宝")
                    && containsAny(text, "开始计算收益", "计算收益")
                    && containsAny(text, "转入成功", "成功转入"))) {
                return "支付宝余额";
            }
        }
        if (containsAny(text, "京东金融", "京东")) return "京东金融";
        return null;
    }

    static String extractPaymentMethodText(String rawText) {
        if (rawText == null || rawText.isEmpty()) return "";
        Matcher m = PAYMENT_METHOD_FIELD.matcher(rawText);
        if (!m.find()) return "";
        String slice = m.group(1);
        if (slice == null) return "";
        slice = PAYMENT_METHOD_STOP.split(slice, 2)[0].trim();
        slice = stripAccountNoise(slice).trim();
        if (slice.isEmpty()) return "";
        // 只保留付款方式本身（允许“银行名 + 储蓄卡/信用卡/尾号(1234)”这种单空格续接），切断后面无关的页面文案
        String[] parts = slice.split("\\s+");
        StringBuilder out = new StringBuilder(parts[0]);
        for (int i = 1; i < parts.length; i++) {
            String next = parts[i];
            boolean walletContinuation = ("微信".equals(parts[0]) && (next.startsWith("零钱")))
                    || ("支付宝".equals(parts[0]) && (next.startsWith("余额")));
            if (walletContinuation || next.matches("^(?:储蓄卡|借记卡|信用卡|银行卡|尾号|\\(?\\d{4}\\)?|（\\d{4}）).*")) {
                out.append(' ').append(next);
            } else {
                break;
            }
        }
        return out.toString().replaceAll("[：:，,。\\s]+$", "").trim();
    }

    static boolean hasExplicitPaymentMethodField(String rawText) {
        return !extractPaymentMethodText(rawText).isEmpty();
    }

    static String stripAccountNoise(String rawText) {
        if (rawText == null || rawText.isEmpty()) return "";
        return ACCOUNT_NOISE_PATTERN.matcher(rawText).replaceAll(" ");
    }

    /**
     * 判断文本是否明确证明扣款/入账账户就是钱包余额（微信零钱 / 支付宝余额），
     * 排除仅靠无明确凭证或广告文案误触发的情况。
     */
    static boolean hasExplicitWalletProof(String rawText, String walletAccount) {
        if (rawText == null || rawText.isEmpty() || walletAccount == null || walletAccount.isEmpty()) {
            return false;
        }
        String method = normalize(extractPaymentMethodText(rawText));
        if (!method.isEmpty()) {
            if (matchBankInText(method) != null
                    || containsAny(method, "银行", "银行卡", "储蓄卡", "信用卡", "借记卡", "尾号")) {
                return false;
            }
            if ("微信零钱".equals(walletAccount)) {
                return containsAny(method, "微信零钱", "零钱通", "零钱");
            }
            if ("支付宝余额".equals(walletAccount)) {
                return containsAny(method, "支付宝余额", "余额宝", "余额");
            }
            return false;
        }
        String cleaned = normalize(stripAccountNoise(rawText));
        if (matchBankInText(cleaned) != null
                || containsAny(cleaned, "银行", "银行卡", "储蓄卡", "信用卡", "借记卡", "尾号")) {
            return false;
        }
        if ("微信零钱".equals(walletAccount)) {
            return containsAny(cleaned,
                    "微信零钱", "零钱支付", "零钱付款", "零钱扣款", "使用零钱", "从零钱",
                    "零钱通支付", "零钱通付款", "零钱通扣款", "使用零钱通",
                    "退回零钱", "退回零钱通", "存入零钱", "已存入零钱", "资金已存入零钱", "到账零钱");
        }
        if ("支付宝余额".equals(walletAccount)) {
            return containsAny(cleaned,
                    "支付宝余额", "余额宝支付", "余额宝付款", "余额宝扣款", "使用余额宝",
                    "余额支付", "余额付款", "余额扣款", "退回余额", "退回余额宝");
        }
        return false;
    }

    /**
     * 判断文本是否处于“选择/更换支付方式”弹窗页面（此时屏幕上同时列出零钱与多张银行卡，绝不可缓存为已选账户）。
     */
    static boolean isPaymentMethodPickerScreen(String rawText) {
        if (rawText == null || rawText.isEmpty()) return false;
        String text = normalize(rawText);
        if (containsAny(text,
                "选择支付方式", "选择付款方式", "选择优先支付方式", "优先使用此支付方式",
                "更换支付方式", "更改支付方式", "添加银行卡付款", "使用新卡付款", "使用其他方式付款")) {
            return true;
        }
        Set<String> mentioned = new LinkedHashSet<>();
        String cleaned = normalize(stripAccountNoise(rawText));
        for (String[] row : BANK_ALIASES) {
            for (int i = 1; i < row.length; i++) {
                if (cleaned.contains(row[i].toLowerCase(Locale.CHINA))) {
                    mentioned.add(row[0]);
                    break;
                }
            }
        }
        if (containsAny(cleaned, "零钱(", "零钱（", "零钱通(", "零钱通（", "微信零钱", "零钱(剩余", "零钱（剩余")) {
            mentioned.add("微信零钱");
        }
        if (containsAny(cleaned, "支付宝余额", "余额宝(", "余额宝（")) {
            mentioned.add("支付宝余额");
        }
        return mentioned.size() >= 2 && !hasExplicitPaymentMethodField(rawText);
    }

    static boolean isBankAccountName(String accountName) {
        if (accountName == null || accountName.trim().isEmpty()) return false;
        String trimmed = accountName.trim();
        if (trimmed.endsWith("银行")) return true;
        for (String[] row : BANK_ALIASES) {
            if (row[0].equals(trimmed)) return true;
        }
        return false;
    }

    /**
     * 判断原文是否提及指定银行账户（支持“招行”<->“招商银行”、“中行”<->“中国银行”等简称匹配）。
     */
    static boolean mentionsBankAccount(String rawText, String bankAccount) {
        if (rawText == null || rawText.isEmpty() || bankAccount == null || bankAccount.isEmpty()) {
            return false;
        }
        String text = normalize(stripAccountNoise(rawText));
        if (text.contains(normalize(bankAccount))) return true;
        for (String[] row : BANK_ALIASES) {
            if (row[0].equals(bankAccount)) {
                for (int i = 1; i < row.length; i++) {
                    if (text.contains(row[i].toLowerCase(Locale.CHINA))) {
                        return true;
                    }
                }
                return false;
            }
        }
        return false;
    }

    static String extractBankForTransfer(String rawText) {
        if (rawText == null || rawText.isEmpty()) return null;
        // 1. 优先只从明确字段（付款方式/资金来源/转出至/到账银行等）提取，完全隔离页面其他位置的银行立减广告
        String methodField = extractPaymentMethodText(rawText);
        if (!methodField.isEmpty()) {
            String fromField = matchBankInText(methodField);
            if (fromField != null) {
                return fromField;
            }
        }
        // 2. 其次先清洗广告/立减噪声，再从正文匹配 21 家银行（全称优先于简称）
        String cleaned = stripAccountNoise(rawText);
        return matchBankInText(cleaned);
    }

    static String matchBankInText(String rawText) {
        if (rawText == null || rawText.isEmpty()) return null;
        String text = normalize(rawText);
        // 先匹配银行全称，避免简称在混合文本中抢跑
        for (String[] row : BANK_ALIASES) {
            if (text.contains(row[0].toLowerCase(Locale.CHINA))) {
                return row[0];
            }
        }
        for (String[] row : BANK_ALIASES) {
            for (int i = 2; i < row.length; i++) {
                if (text.contains(row[i].toLowerCase(Locale.CHINA))) {
                    return row[0];
                }
            }
        }
        return null;
    }

    private static String matchBankFromSource(String src) {
        if (src == null || src.isEmpty()) return null;
        if (containsAny(src, "cmb")) return "招商银行";
        if (containsAny(src, "boc")) return "中国银行";
        if (containsAny(src, "czbank")) return "浙商银行";
        if (containsAny(src, "icbc")) return "工商银行";
        if (containsAny(src, "bankcomm")) return "交通银行";
        return matchBankInText(src);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.CHINA);
    }

    private static boolean containsAny(String text, String... needles) {
        if (text == null || text.length() == 0) {
            return false;
        }
        for (String needle : needles) {
            if (text.contains(needle.toLowerCase(Locale.CHINA))) {
                return true;
            }
        }
        return false;
    }
}
