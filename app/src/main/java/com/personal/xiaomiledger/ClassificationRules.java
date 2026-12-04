package com.personal.xiaomiledger;

import java.util.Locale;

final class ClassificationRules {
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
        if (containsAny(src, "招商银行", "招行", "cmb")) return "招商银行";
        if (containsAny(src, "中国银行", "中行", "boc")) return "中国银行";
        if (containsAny(src, "交通银行", "交行")) return "交通银行";
        if (containsAny(src, "浙商银行", "浙商", "czbank")) return "浙商银行";
        if (containsAny(src, "工商银行", "工行")) return "工商银行";
        if (containsAny(src, "农业银行", "农行")) return "农业银行";
        if (containsAny(src, "建设银行", "建行")) return "建设银行";
        if (containsAny(src, "邮储银行", "邮政储蓄")) return "邮储银行";
        if (containsAny(src, "中信银行")) return "中信银行";
        if (containsAny(src, "浦发银行")) return "浦发银行";
        if (containsAny(src, "平安银行")) return "平安银行";
        if (containsAny(src, "兴业银行")) return "兴业银行";
        if (containsAny(src, "民生银行")) return "民生银行";
        if (containsAny(src, "光大银行")) return "光大银行";
        if (containsAny(src, "广发银行")) return "广发银行";
        if (containsAny(src, "长安通互联互通卡", "长安通", "互联互通卡")) return "长安通互联互通卡";

        String text = normalize((rawText == null ? "" : rawText) + " " + (sourceApp == null ? "" : sourceApp));
        if (containsAny(text, "招商银行", "招行", "cmb")) return "招商银行";
        if (containsAny(text, "中国银行", "中行", "boc")) return "中国银行";
        if (containsAny(text, "交通银行", "交行")) return "交通银行";
        if (containsAny(text, "浙商银行", "浙商", "czbank")) return "浙商银行";
        if (containsAny(text, "长安通互联互通卡", "长安通", "互联互通卡")) return "长安通互联互通卡";
        if (containsAny(text, "银行", "银行卡", "储蓄卡", "信用卡", "借记卡")) return "未确认账户";
        if (containsAny(text, "微信零钱", "零钱通", "零钱支付", "退回零钱", "存入零钱")
                || text.matches(".*(?:支付方式|付款方式)[:：\\s]*零钱.*")) return "微信零钱";
        if (containsAny(text, "支付宝余额", "余额宝", "余额支付", "退回余额")
                || (containsAny(text, "支付宝") && text.matches(".*(?:支付方式|付款方式)[:：\\s]*余额.*"))) return "支付宝余额";
        if (containsAny(text, "京东金融", "京东")) return "京东金融";
        return "未确认账户";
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
