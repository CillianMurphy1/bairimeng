package com.personal.xiaomiledger;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class PaymentParser {
    private static final Set<String> WATCHED_PACKAGES = new HashSet<>(Arrays.asList(
            "com.tencent.mm",
            "com.eg.android.AlipayGphone",
            "com.taobao.taobao",
            "com.unionpay",
            "com.mipay.wallet",
            "com.miui.tsmclient",
            "com.jingdong.app.mall",
            "com.sankuai.meituan",
            "com.sankuai.meituan.takeoutnew",
            "me.ele",
            "com.xunmeng.pinduoduo",
            "com.sdu.didi.psnger",
            "com.chinamworld.main",
            "com.chinamworld.bocmbci",
            "com.bankcomm.Bankcomm",
            "cmb.pb",
            "com.czbank.mbank",
            "com.icbc",
            "com.android.bankabc",
            "com.yitong.mbank.psbc",
            "com.ecitic.bank.mobile",
            "cn.com.spdb.mobilebank.per",
            "com.pingan.paces.ccms",
            "com.cib.cibmb",
            "cn.com.cmbc.newmbank",
            "com.cmbc.cn.webapp",
            "com.cebbank.mobile.cemb",
            "com.cgbchina.xpt"
    ));

    private static final Set<String> IGNORED_SYSTEM_PACKAGES = new HashSet<>(Arrays.asList(
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.phone",
            "com.android.server.telecom",
            "com.android.incallui",
            "com.android.bluetooth",
            "com.android.nfc",
            "com.android.packageinstaller",
            "com.android.vending",
            "com.android.shell",
            "com.android.cellbroadcastreceiver",
            "com.android.networkstack",
            "com.android.networkstack.tethering",
            "com.android.wifi.resources",
            "com.miui.securitycenter",
            "com.miui.powerkeeper",
            "com.miui.networkassistant",
            "com.miui.systemAdSolution",
            "com.miui.analytics",
            "com.miui.cloudservice",
            "com.miui.cloudbackup",
            "com.miui.gallery",
            "com.miui.home",
            "com.miui.weather2",
            "com.miui.cleanmaster",
            "com.miui.daemon",
            "com.miui.barrage",
            "com.miui.screenrecorder",
            "com.miui.bugreport",
            "com.miui.updater",
            "com.miui.packageinstaller",
            "com.miui.hybrid",
            "com.miui.voiceassist",
            "com.miui.mishare.connectivity",
            "com.miui.greenguard",
            "com.miui.aod",
            "com.miui.notification",
            "com.miui.contentextension",
            "com.xiaomi.mirror",
            "com.xiaomi.misettings",
            "com.xiaomi.xmsf",
            "com.xiaomi.market",
            "com.xiaomi.bluetooth",
            "com.xiaomi.finddevice",
            "com.xiaomi.account",
            "com.xiaomi.simactivate.service",
            "com.xiaomi.joyose",
            "com.xiaomi.aiasst.service",
            "com.xiaomi.mtb",
            "com.xiaomi.otrpbroker",
            "com.xiaomi.mipicks",
            "com.xiaomi.gamecenter",
            "com.xiaomi.interconnection",
            "com.xiaomi.continuity",
            "com.xiaomi.barrage",
            "com.xiaomi.macro",
            "com.xiaomi.location.fused",
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.google.android.networkstack",
            "com.google.android.networkstack.tethering"
    ));

    private static final Pattern AMOUNT_PATTERN = Pattern.compile(
            "(?:人民币|RMB|CNY|￥|¥)?\\s*([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.([0-9]{1,2}))?(?![0-9,.])\\s*元?");
    private static final Pattern LABELED_AMOUNT_PATTERN = Pattern.compile(
            "(?:实付|实付款|支付金额|付款金额|订单金额|合计|共计|扣款金额|消费金额|交易金额|支出金额|入账金额|到账金额|退款金额)[:：\\s]*(?:人民币|RMB|CNY|￥|¥)?\\s*([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.([0-9]{1,2}))?(?![0-9,.])\\s*元?");
    private static final Pattern BANK_AMOUNT_PATTERN = Pattern.compile(
            "(?:消费|支出|扣款|付款|支付|转出|取现|缴费|借记|入账|到账|转入|收款|收到|存入|贷记|来账|退款|充值|增加|金额|买入|买金|购金|购买|卖金|卖出|赎回|打款|资金)[^0-9￥¥]{0,24}(?:人民币|RMB|CNY|￥|¥)?\\s*([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.([0-9]{1,2}))?(?![0-9,.])\\s*元?");
    private static final Pattern GOLD_AMOUNT_PATTERN = Pattern.compile(
            "(?:买入|买金|购金|购买|卖金|卖出|赎回|打款|资金|成交金额|交易金额)[^0-9￥¥元克gG]{0,16}(?:人民币|RMB|CNY|￥|¥)?\\s*([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.([0-9]{1,2}))?(?![0-9,.])\\s*元(?![/／]?(?:克|g|G))");
    private static final Pattern MERCHANT_PAY_TO = Pattern.compile("(?:支付给|付款给|转账给|向)([^，,。；;\\n]{2,24}?)(?:付款|支付|转账|消费|扣款|支出|交易|，|,|。|；|;|\\n|$)");
    private static final Pattern MERCHANT_LABEL = Pattern.compile("(?:商户名称|商户|收款方|对方|店铺|商家)[:：\\s]+([^，,。；;\\n]{2,24})");
    private static final Pattern MERCHANT_AT_SHOP = Pattern.compile("(?:在|于)([^，,。；;\\n0-9]{2,20}?)(?:消费|支付|付款|扣款|刷卡|扫码)");
    private static final Pattern TAOBAO_SUCCESS_TITLE = Pattern.compile("支付成功\\s+(.{2,50}?)(?:\\s+查看订单|\\s+本单奖励|\\s+该宝贝|$)");
    private static final Pattern OBSERVED_THIRD_PARTY_FINANCE_PATTERN = Pattern.compile(
            "(?:你|您)\\s*关注的\\s*@?[^，,。；;\\n]{0,60}(?:有\\s*(?:1|一)\\s*笔|黄金交易|买入|卖出|买金|卖金|支付|付款|收入|支出|到账)");
    private static final Pattern OBSERVED_SOCIAL_FINANCE_PATTERN = Pattern.compile(
            "(?:关注(?:的|的人|用户|好友)?|好友|达人|社区|动态|@)[^，,。；;\\n]{0,80}(?:黄金|黄金交易|买入|卖出|买金|卖金|购金|支付|付款|收入|支出|到账)"
                    + "|(?:黄金|黄金交易|买入|卖出|买金|卖金|购金|支付|付款|收入|支出|到账)[^，,。；;\\n]{0,80}(?:关注|好友|达人|社区|动态|@)");

    private PaymentParser() {
    }

    static boolean shouldIgnoreNotification(StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null) {
            return true;
        }
        String pkg = sbn.getPackageName();
        if (isIgnoredSystemPackage(pkg)) {
            return true;
        }
        Notification notification = sbn.getNotification();
        int flags = notification.flags;
        if (sbn.isOngoing()
                || (flags & (Notification.FLAG_ONGOING_EVENT
                | Notification.FLAG_FOREGROUND_SERVICE
                | Notification.FLAG_GROUP_SUMMARY)) != 0) {
            return true;
        }
        String category = notification.category;
        if (category != null) {
            if (Notification.CATEGORY_SYSTEM.equals(category)
                    || Notification.CATEGORY_SERVICE.equals(category)
                    || Notification.CATEGORY_PROGRESS.equals(category)
                    || Notification.CATEGORY_TRANSPORT.equals(category)
                    || Notification.CATEGORY_CALL.equals(category)
                    || Notification.CATEGORY_ALARM.equals(category)
                    || Notification.CATEGORY_NAVIGATION.equals(category)
                    || Notification.CATEGORY_RECOMMENDATION.equals(category)
                    || "stopwatch".equals(category)
                    || "workout".equals(category)
                    || "location_sharing".equals(category)) {
                return true;
            }
        }
        return false;
    }

    static boolean isIgnoredSystemPackage(String packageName) {
        if (packageName == null || packageName.trim().isEmpty()) {
            return true;
        }
        if (isSmsPackage(packageName) || WATCHED_PACKAGES.contains(packageName)) {
            return false;
        }
        if (IGNORED_SYSTEM_PACKAGES.contains(packageName)) {
            return true;
        }
        return packageName.startsWith("com.android.providers.")
                || packageName.startsWith("com.android.networkstack")
                || packageName.startsWith("com.google.android.networkstack")
                || packageName.startsWith("com.qualcomm.")
                || packageName.startsWith("vendor.")
                || packageName.startsWith("com.xiaomi.interconnection")
                || packageName.startsWith("com.xiaomi.continuity")
                || packageName.startsWith("com.miui.mishare");
    }

    static boolean isDeviceOrSystemNotice(String packageName, String raw) {
        if (packageName != null && !packageName.isEmpty() && isIgnoredSystemPackage(packageName)) {
            return true;
        }
        if (raw == null || raw.isEmpty()) {
            return false;
        }
        if (containsAny(raw,
                "个人热点", "便携式热点", "移动热点", "手机热点", "开启热点", "热点已开启", "已开启热点",
                "热点共享", "已共享网络", "网络共享已开启", "USB网络共享", "蓝牙网络共享",
                "设备已连接到热点", "已连接至热点", "台设备已连接", "已连接1台设备", "已连接 1 台设备",
                "跨屏协作", "妙享桌面", "小米互传", "互联互通服务", "无线调试", "USB调试",
                "正在通过USB", "文件传输已开启", "媒体设备(MTP)", "正在充电", "快速充电中")) {
            return true;
        }
        boolean trustedChannel = WATCHED_PACKAGES.contains(packageName) || isSmsPackage(packageName);
        if (!trustedChannel
                && containsAny(raw,
                "热点", "台设备", "连接设备", "设备已连接", "已连接设备", "耗电", "耗电量", "发热量",
                "Wi-Fi", "WLAN", "蓝牙", "低电量", "存储空间", "正在下载", "下载完成",
                "系统更新", "应用更新", "录屏", "投屏", "闹钟", "倒计时", "天气", "空气质量")
                && !containsAny(raw, "银行卡", "借记卡", "储蓄卡", "信用卡", "动账提醒", "微信支付", "支付宝", "¥", "￥", "元")) {
            return true;
        }
        return false;
    }

    static ParsedPayment parse(StatusBarNotification sbn) {
        if (shouldIgnoreNotification(sbn)) {
            return null;
        }
        String packageName = sbn.getPackageName();

        String raw = rawText(sbn);
        if (raw.length() == 0) {
            return null;
        }
        if (isDeviceOrSystemNotice(packageName, raw)) {
            return null;
        }
        if (isObservedThirdPartyFinanceNotice(packageName, raw)) {
            return null;
        }
        if (isFailedGoldNotice(raw)) {
            return null;
        }
        if (isPromotionalOrQuotaNotice(raw) && !isGoldTradeNotice(raw) && !isTransitCardNotification(packageName, raw)) {
            return null;
        }
        boolean watchedPackage = WATCHED_PACKAGES.contains(packageName);
        boolean merchantApp = isMerchantAppPackage(packageName);
        if (merchantApp && !isExplicitMerchantPaymentOrRefund(raw)) {
            return null;
        }
        boolean bankMovementPackage = !watchedPackage && looksLikeBankMovement(raw);
        boolean transitCardPackage = isTransitCardNotification(packageName, raw);
        if (!watchedPackage && !bankMovementPackage && !transitCardPackage) {
            return null;
        }
        String type = transitCardPackage
                ? detectTransitType(raw)
                : ((isBankPackage(packageName) || bankMovementPackage) ? detectBankType(raw) : detectType(raw));
        if (type == null && (isBankPackage(packageName) || bankMovementPackage) && looksLikeBankMovement(raw)) {
            type = "expense";
        }
        if (type == null) {
            return null;
        }
        boolean goldNotice = isGoldTradeNotice(raw);
        Long amountCents = "com.taobao.taobao".equals(packageName)
                ? findLabeledAmount(raw)
                : (goldNotice ? findGoldAmount(raw)
                : (transitCardPackage ? findAmount(raw) : ((isBankPackage(packageName) || bankMovementPackage) ? findBankAmount(raw) : findPreferredAmount(raw))));
        if (amountCents == null) {
            if (("com.taobao.taobao".equals(packageName) && raw.contains("支付成功"))
                    || (isWechatPackage(packageName) && isWechatIncomeReceipt(raw))
                    || (isBankPackage(packageName) && looksLikeBankMovement(raw))
                    || (isSmsPackage(packageName) && hasBankIdentity(raw) && containsAny(raw, "动账提醒", "动账", "账户变动", "交易提醒"))) {
                amountCents = 0L;
            } else {
                return null;
            }
        }
        if (amountCents < 0) {
            return null;
        }

        ParsedPayment parsed = new ParsedPayment();
        parsed.type = type;
        parsed.amountCents = amountCents;
        parsed.sourcePackage = packageName;
        parsed.sourceApp = sourceName(packageName, raw);
        parsed.rawText = raw;
        parsed.merchant = transitCardPackage ? findTransitMerchant(raw) : findMerchant(raw, parsed.sourceApp);
        if ("com.taobao.taobao".equals(packageName)) {
            String taobaoTitle = findTaobaoTitle(raw);
            if (taobaoTitle.length() > 0) {
                parsed.merchant = taobaoTitle;
            }
        } else if (parsed.merchant.isEmpty() && merchantApp) {
            parsed.merchant = parsed.sourceApp;
        }
        parsed.occurredAt = sbn.getPostTime() > 0 ? sbn.getPostTime() : System.currentTimeMillis();
        parsed.notificationKey = notificationKey(packageName, type, amountCents, raw, parsed.occurredAt);
        return parsed;
    }

    static ParsedPayment parseRawText(String packageName, String rawText, long occurredAt) {
        if (packageName != null && !packageName.isEmpty() && isIgnoredSystemPackage(packageName)) {
            return null;
        }
        String raw = normalize(rawText);
        if (raw.length() == 0) {
            return null;
        }
        if (isDeviceOrSystemNotice(packageName, raw)) {
            return null;
        }
        boolean watchedPackage = WATCHED_PACKAGES.contains(packageName);
        boolean merchantApp = isMerchantAppPackage(packageName);
        if (merchantApp && !isExplicitMerchantPaymentOrRefund(raw)) {
            return null;
        }
        boolean bankMovementPackage = !watchedPackage && looksLikeBankMovement(raw);
        boolean transitCardPackage = isTransitCardNotification(packageName, raw);
        if (!watchedPackage && !bankMovementPackage && !transitCardPackage) {
            return null;
        }
        if (isObservedThirdPartyFinanceNotice(packageName, raw)) {
            return null;
        }
        if (isFailedGoldNotice(raw)) {
            return null;
        }
        if (isPromotionalOrQuotaNotice(raw) && !isGoldTradeNotice(raw) && !isTransitCardNotification(packageName, raw)) {
            return null;
        }
        String type = transitCardPackage ? detectTransitType(raw) : ((isBankPackage(packageName) || bankMovementPackage) ? detectBankType(raw) : detectType(raw));
        if (type == null && (isBankPackage(packageName) || bankMovementPackage) && looksLikeBankMovement(raw)) {
            type = "expense";
        }
        if (type == null) {
            return null;
        }
        boolean goldNotice = isGoldTradeNotice(raw);
        Long amountCents = "com.taobao.taobao".equals(packageName)
                ? findLabeledAmount(raw)
                : (goldNotice ? findGoldAmount(raw)
                : (transitCardPackage ? findAmount(raw) : ((isBankPackage(packageName) || bankMovementPackage) ? findBankAmount(raw) : findPreferredAmount(raw))));
        if (amountCents == null) {
            if (("com.taobao.taobao".equals(packageName) && raw.contains("支付成功"))
                    || (isWechatPackage(packageName) && isWechatIncomeReceipt(raw))
                    || (isBankPackage(packageName) && looksLikeBankMovement(raw))
                    || (isSmsPackage(packageName) && hasBankIdentity(raw) && containsAny(raw, "动账提醒", "动账", "账户变动", "交易提醒"))) {
                amountCents = 0L;
            } else {
                return null;
            }
        }
        if (amountCents < 0) {
            return null;
        }
        String srcName = sourceName(packageName, raw);
        String merchant = transitCardPackage ? findTransitMerchant(raw) : findMerchant(raw, srcName);
        if ("com.taobao.taobao".equals(packageName)) {
            String taobaoTitle = findTaobaoTitle(raw);
            if (taobaoTitle.length() > 0) {
                merchant = taobaoTitle;
            }
        } else if (merchant.isEmpty() && merchantApp) {
            merchant = srcName;
        }
        ParsedPayment parsed = new ParsedPayment();
        parsed.type = type;
        parsed.amountCents = amountCents;
        parsed.sourcePackage = packageName;
        parsed.sourceApp = srcName;
        parsed.rawText = raw;
        parsed.merchant = merchant;
        // AccessibilityEvent time is uptime; persist wall clock only.
        parsed.occurredAt = occurredAt >= 1000000000000L && occurredAt <= System.currentTimeMillis() + 60000L
                ? occurredAt : System.currentTimeMillis();
        parsed.notificationKey = "access:" + packageName + ":" + type + ":" + amountCents + ":" + parsed.occurredAt + ":" + raw.hashCode();
        return parsed;
    }

    private static String notificationKey(String packageName, String type, long amountCents, String raw, long occurredAt) {
        long time = occurredAt > 0 ? occurredAt : System.currentTimeMillis();
        int rawHash = raw.hashCode();
        int hash = rawHash == Integer.MIN_VALUE ? 0 : Math.abs(rawHash);
        if (isBankPackage(packageName) || isPaymentAppPackage(packageName) || looksLikeBankMovement(raw) || isTransitCardNotification(packageName, raw)) {
            return "notify:" + packageName + ":" + type + ":" + amountCents + ":" + time + ":" + hash;
        }
        long bucket = time / 120000L;
        return "notify:" + packageName + ":" + type + ":" + amountCents + ":" + bucket + ":" + hash;
    }

    private static String detectType(String raw) {
        String goldType = detectGoldTradeType(raw);
        if (goldType != null) {
            return goldType;
        }
        if (isExplicitRefundNotice(raw)) {
            return "refund";
        }
        if (containsAny(raw, "到账", "入账", "收到转账", "转账已收款", "已收款", "转入", "收入", "收款到账", "红包已到账")) {
            return "income";
        }
        if (containsAny(raw, "支付", "付款", "消费", "扣款", "支出", "已付", "交易成功", "扫码", "动账提醒", "车费已扣", "已自动扣款")) {
            return "expense";
        }
        return null;
    }

    private static String detectBankType(String raw) {
        String goldType = detectGoldTradeType(raw);
        if (goldType != null) {
            return goldType;
        }
        if (isExplicitRefundNotice(raw)) {
            return "refund";
        }
        // 排除对手方标签（如“收款方/入账账户”），且银行卡通知里的“充值”（话费/交通卡/饭卡充值）属于支出而非银行入账
        String cleaned = raw.replaceAll("(?:收款|入账|转入)(?:方|人|账户|账号|银行|商户)", "");
        if (containsAny(cleaned,
                "入账", "到账", "收款", "收入", "转入", "收到", "贷记", "来账", "存入")
                || (cleaned.contains("增加") && hasBankIdentity(raw)
                && (containsAny(raw, "余额", "账户", "尾号", "存款", "活期") || findBankAmount(raw) != null))) {
            return "income";
        }
        if (containsAny(cleaned,
                "扣款", "消费", "支出", "付款", "支付", "转出", "借记", "快捷支付", "取现", "缴费")) {
            return "expense";
        }
        if (containsAny(cleaned, "动账提醒", "动账", "账户变动", "交易提醒")) {
            return "expense";
        }
        return null;
    }

    static boolean isExplicitRefundNotice(String raw) {
        if (raw == null || raw.isEmpty() || isGoldTradeNotice(raw)) {
            return false;
        }
        if (containsAny(raw, "申请退款", "退款审核", "退款处理中", "退款失败", "退款关闭", "取消退款", "维权")) {
            return false;
        }
        return containsAny(raw, "退款成功", "退款到账", "已退款", "退回零钱", "退回余额", "原路退回",
                "退回银行卡", "消费退货", "退款金额", "收到退款", "退货入账", "退款入账")
                || (raw.contains("退款") && containsAny(raw, "到账", "入账", "退回", "成功", "元", "¥", "￥"));
    }

    private static boolean containsAny(String text, String... values) {
        if (text == null || text.isEmpty()) return false;
        for (String value : values) {
            if (text.contains(value)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isBankPackage(String packageName) {
        return "com.chinamworld.main".equals(packageName)
                || "com.chinamworld.bocmbci".equals(packageName)
                || "com.bankcomm.Bankcomm".equals(packageName)
                || "cmb.pb".equals(packageName)
                || "com.czbank.mbank".equals(packageName)
                || "com.icbc".equals(packageName)
                || "com.android.bankabc".equals(packageName)
                || "com.yitong.mbank.psbc".equals(packageName)
                || "com.ecitic.bank.mobile".equals(packageName)
                || "cn.com.spdb.mobilebank.per".equals(packageName)
                || "com.pingan.paces.ccms".equals(packageName)
                || "com.cib.cibmb".equals(packageName)
                || "cn.com.cmbc.newmbank".equals(packageName)
                || "com.cmbc.cn.webapp".equals(packageName)
                || "com.cebbank.mobile.cemb".equals(packageName)
                || "com.cgbchina.xpt".equals(packageName);
    }

    private static boolean isSmsPackage(String packageName) {
        if (packageName == null || packageName.isEmpty()) return false;
        return "com.android.mms".equals(packageName)
                || "com.miui.mms".equals(packageName)
                || "com.xiaomi.mms".equals(packageName)
                || "com.google.android.apps.messaging".equals(packageName)
                || packageName.contains(".mms")
                || packageName.endsWith(".messaging");
    }

    private static boolean isMerchantAppPackage(String packageName) {
        return "com.taobao.taobao".equals(packageName)
                || "com.jingdong.app.mall".equals(packageName)
                || "com.sankuai.meituan".equals(packageName)
                || "com.sankuai.meituan.takeoutnew".equals(packageName)
                || "me.ele".equals(packageName)
                || "com.xunmeng.pinduoduo".equals(packageName)
                || "com.sdu.didi.psnger".equals(packageName);
    }

    private static boolean isExplicitMerchantPaymentOrRefund(String raw) {
        if (raw == null || raw.isEmpty()) return false;
        if (containsAny(raw, "满减", "立减", "领券", "优惠券", "红包雨", "免单", "邀你", "抢购", "限时",
                "特惠", "抽奖", "返现", "助力", "签到", "骑手", "已送达", "已发货", "已签收", "待付款", "未支付", "正在派送")) {
            return false;
        }
        return containsAny(raw, "支付成功", "付款成功", "扣款成功", "已支付", "交易成功", "实付", "实付款",
                "支付金额", "车费已扣", "已自动扣款", "退款成功", "退款到账", "已退款", "原路退回");
    }

    private static boolean isWechatPackage(String packageName) {
        return "com.tencent.mm".equals(packageName);
    }

    private static boolean isPaymentAppPackage(String packageName) {
        return "com.tencent.mm".equals(packageName)
                || "com.eg.android.AlipayGphone".equals(packageName)
                || "com.taobao.taobao".equals(packageName)
                || "com.unionpay".equals(packageName)
                || "com.mipay.wallet".equals(packageName)
                || "com.miui.tsmclient".equals(packageName);
    }

    private static boolean isJdFinancePackage(String packageName) {
        return "com.jd.jrapp".equals(packageName);
    }

    private static boolean isWechatIncomeReceipt(String raw) {
        return containsAny(raw, "红包已到账", "微信红包已到账", "收到红包", "转账已收款",
                "收到转账", "收款到账", "已收款", "退款到账", "退回零钱");
    }

    private static boolean isTransitCardNotification(String raw) {
        return isTransitCardNotification("", raw);
    }

    private static boolean isTransitCardNotification(String packageName, String raw) {
        if (raw == null || isBankPackage(packageName)) {
            return false;
        }
        // 银行卡或钱包扣款充值长安通属于银行/钱包支出，不应误识别为交通卡入账
        if (containsAny(raw, "银行卡", "借记卡", "储蓄卡", "信用卡", "中国银行", "交通银行", "招商银行", "浙商银行")
                && containsAny(raw, "消费", "扣款", "支出", "付款", "支付")) {
            return false;
        }
        boolean miWallet = "com.mipay.wallet".equals(packageName) || "com.miui.tsmclient".equals(packageName);
        boolean cardWord = containsAny(raw, "长安通", "互联互通卡")
                || (miWallet && containsAny(raw, "交通卡", "交通联合", "地铁卡", "公交卡"));
        return cardWord && containsAny(raw, "地铁", "公交", "充值", "扣费", "消费", "出站", "进站", "刷卡");
    }

    private static String detectTransitType(String raw) {
        if (containsAny(raw, "充值", "充值成功", "充值到账", "已充值", "充卡")) {
            return "income";
        }
        if (containsAny(raw, "地铁", "公交", "扣费", "消费", "出站", "进站", "刷卡")) {
            return "expense";
        }
        return null;
    }

    private static boolean hasBankIdentity(String raw) {
        return containsAny(raw,
                "银行", "中行", "交行", "招行", "浙商", "工行", "农行", "建行", "邮储",
                "中信", "浦发", "民生", "兴业", "光大", "华夏", "广发", "平安",
                "借记卡", "储蓄卡", "信用卡", "银行卡", "尾号", "动账提醒", "账户变动",
                "银联", "云闪付", "网联", "财付通");
    }

    private static boolean hasBankMovementVerb(String raw) {
        if (containsAny(raw, "动账提醒", "动账", "账户变动", "交易提醒",
                "消费", "支出", "扣款", "付款", "支付", "转出", "取现", "缴费", "借记", "快捷支付",
                "入账", "到账", "转入", "收款", "收到", "存入", "贷记", "来账", "退款",
                "余额增加", "余额减少", "活期增加", "交易金额", "消费金额")) {
            return true;
        }
        return raw.contains("增加")
                && (containsAny(raw, "余额", "账户", "尾号", "存款", "活期") || findBankAmount(raw) != null);
    }

    private static boolean looksLikeBankMovement(String raw) {
        if (raw == null || raw.isEmpty()) {
            return false;
        }
        if (isDeviceOrSystemNotice("", raw) || isObservedThirdPartyFinanceNotice(raw) || isFailedGoldNotice(raw)) {
            return false;
        }
        if (isPromotionalOrQuotaNotice(raw) && !isGoldTradeNotice(raw) && !isTransitCardNotification(raw)) {
            return false;
        }
        if (isGoldTradeNotice(raw)) {
            return true;
        }
        return hasBankIdentity(raw) && hasBankMovementVerb(raw);
    }

    private static String detectGoldTradeType(String raw) {
        if (!isGoldTradeNotice(raw)) {
            return null;
        }
        if (containsAny(raw, "买金", "买入", "购金", "购买黄金", "申购")) {
            return "expense";
        }
        if (containsAny(raw, "卖金", "卖出", "赎回", "卖出黄金")) {
            return "income";
        }
        return null;
    }

    private static boolean isFailedGoldNotice(String raw) {
        return raw != null
                && containsAny(raw, "黄金", "买金", "卖金", "积存金")
                && containsAny(raw, "失败", "未成功", "撤单", "已撤销", "已取消", "待确认", "处理中", "审核中", "受理中", "预约");
    }

    private static boolean isGoldTradeNotice(String raw) {
        return raw != null
                && !containsAny(raw, "测试提醒", "黄金雷达", "Webhook",
                        "失败", "未成功", "撤单", "已撤销", "已取消", "待确认", "处理中", "审核中", "受理中", "预约")
                && !isPromotionalOrQuotaNotice(raw)
                && !isObservedThirdPartyFinanceNotice(raw)
                && containsAny(raw, "黄金", "买金", "卖金", "积存金")
                && containsAny(raw, "确认成功", "买入成功", "买金成功", "购金成功", "卖金成功", "卖出成功", "赎回成功",
                        "成交", "到账", "打款", "已买入", "已卖出", "已赎回", "已扣款");
    }

    private static boolean isObservedThirdPartyFinanceNotice(String packageName, String raw) {
        return isObservedThirdPartyFinanceNotice(raw)
                || (isJdFinancePackage(packageName) && isJdObservedGoldNotice(raw));
    }

    private static boolean isObservedThirdPartyFinanceNotice(String raw) {
        if (raw == null) {
            return false;
        }
        return OBSERVED_THIRD_PARTY_FINANCE_PATTERN.matcher(raw).find()
                || OBSERVED_SOCIAL_FINANCE_PATTERN.matcher(raw).find()
                || (containsAny(raw, "你关注的", "您关注的", "关注的@", "关注的人", "关注用户")
                && containsAny(raw, "有1笔", "有一笔", "支付", "付款", "收入", "支出", "到账", "黄金", "黄金交易", "买入", "卖出", "买金", "卖金"));
    }

    private static boolean isJdObservedGoldNotice(String raw) {
        if (raw == null || !containsAny(raw, "黄金", "黄金交易", "买金", "卖金", "购金")) {
            return false;
        }
        return containsAny(raw, "关注", "好友", "达人", "社区", "动态", "订阅", "博主", "大V", "@",
                "有1笔", "有一笔", "买入了", "卖出了", "购买了", "卖出了一笔");
    }

    private static boolean isPromotionalOrQuotaNotice(String raw) {
        if (raw == null || raw.length() == 0) {
            return false;
        }
        if (containsAny(raw, "测试提醒", "黄金雷达", "Webhook")) {
            return true;
        }
        if (containsAny(raw, "验证码", "登录", "密码")) {
            return true;
        }
        if ((containsAny(raw, "中国移动", "10086")
                && containsAny(raw, "卡券", "券到账", "充值券", "话费券")
                && containsAny(raw, "到账提醒", "发放成功", "已发放", "查看使用", "本月有效", "中国移动APP"))
                || (containsAny(raw, "卡券到账提醒", "充值券已发放", "充值券发放", "话费券到账")
                && containsAny(raw, "查看使用", "本月有效", "发放成功", "已发放"))) {
            return true;
        }
        if (containsAny(raw, "额度", "预估额度", "授信", "借款额度", "贷款额度", "可借", "可申请")
                && containsAny(raw, "领取", "查收", "查看", "避免失效", "失效", "获", "最高")) {
            return true;
        }
        if (containsAny(raw, "优惠", "特惠", "权益", "活动", "卡券", "充值券", "话费券", "流量", "获赠", "赠送", "礼包", "红包雨", "抽奖")
                && containsAny(raw, "领取", "点击", "链接", "http", "回复", "退订", "用券", "可享", "参与", "规则", "到期")) {
            return true;
        }
        return containsAny(raw, "充值30元到账35元", "充30元到账35元", "充值可享", "充值优惠", "用券充值");
    }

    static Long findPreferredAmount(String raw) {
        Long labeled = findLabeledAmount(raw);
        return labeled != null ? labeled : findAmount(raw);
    }

    private static Long findAmount(String raw) {
        Matcher matcher = AMOUNT_PATTERN.matcher(raw);
        while (matcher.find()) {
            String token = matcher.group();
            int numStart = matcher.start(1);
            int numEnd = matcher.end(2) >= 0 ? matcher.end(2) : matcher.end(1);
            if (!containsAny(token, "元", "￥", "¥", "人民币", "RMB", "CNY")) {
                continue;
            }
            if (isInvalidAmountContext(raw, numStart, numEnd)) {
                continue;
            }
            Long cents = centsFromGroups(matcher.group(1), matcher.group(2));
            if (cents != null) {
                return cents;
            }
        }
        return null;
    }

    private static Long findLabeledAmount(String raw) {
        Matcher matcher = LABELED_AMOUNT_PATTERN.matcher(raw);
        if (!matcher.find()) {
            return null;
        }
        return centsFromGroups(matcher.group(1), matcher.group(2));
    }

    static Long findGoldAmount(String raw) {
        if (raw == null || raw.length() == 0) {
            return null;
        }
        Matcher goldMatcher = GOLD_AMOUNT_PATTERN.matcher(raw);
        while (goldMatcher.find()) {
            if (isInvalidGoldAmountContext(raw, goldMatcher.start(1), goldMatcher.end())) {
                continue;
            }
            return centsFromGroups(goldMatcher.group(1), goldMatcher.group(2));
        }
        Matcher labeledMatcher = LABELED_AMOUNT_PATTERN.matcher(raw);
        while (labeledMatcher.find()) {
            if (isInvalidGoldAmountContext(raw, labeledMatcher.start(1), labeledMatcher.end())) {
                continue;
            }
            return centsFromGroups(labeledMatcher.group(1), labeledMatcher.group(2));
        }
        Matcher matcher = AMOUNT_PATTERN.matcher(raw);
        while (matcher.find()) {
            String token = matcher.group();
            if (!containsAny(token, "元", "￥", "¥", "人民币", "RMB", "CNY")) {
                continue;
            }
            if (isInvalidGoldAmountContext(raw, matcher.start(1), matcher.end())) {
                continue;
            }
            Long cents = centsFromGroups(matcher.group(1), matcher.group(2));
            if (cents != null) {
                return cents;
            }
        }
        return null;
    }

    private static boolean isInvalidGoldAmountContext(String raw, int numStart, int matchEnd) {
        String before = raw.substring(Math.max(0, numStart - 10), numStart);
        String after = raw.substring(matchEnd, Math.min(raw.length(), matchEnd + 6));
        if (containsAny(before, "余额", "剩余", "可用", "限额", "单价", "金价", "克价", "参考价", "均价", "奖励", "可享", "满")) {
            return true;
        }
        return after.startsWith("/克") || after.startsWith("／克")
                || after.startsWith("/g") || after.startsWith("/G")
                || after.startsWith("克") || after.startsWith("g") || after.startsWith("G");
    }

    private static Long findBankAmount(String raw) {
        Long labeled = findLabeledAmount(raw);
        if (labeled != null) {
            return labeled;
        }
        Matcher matcher = BANK_AMOUNT_PATTERN.matcher(raw);
        while (matcher.find()) {
            int numStart = matcher.start(1);
            int numEnd = matcher.end(2) >= 0 ? matcher.end(2) : matcher.end(1);
            if (isInvalidAmountContext(raw, numStart, numEnd)) {
                continue;
            }
            String matched = matcher.group();
            boolean hasCurrency = containsAny(matched, "元", "人民币", "RMB", "CNY", "￥", "¥");
            boolean hasDecimal = matcher.group(2) != null;
            if (!hasCurrency && !hasDecimal) {
                continue;
            }
            Long cents = centsFromGroups(matcher.group(1), matcher.group(2));
            if (cents != null) {
                return cents;
            }
        }
        // Only fall back to currency-tagged amount when an explicit transaction verb is present (not balance-only alerts).
        if (containsAny(raw, "消费", "支出", "扣款", "付款", "支付", "转出", "取现", "缴费", "借记",
                "入账", "到账", "转入", "收款", "收到", "存入", "贷记", "来账", "退款", "增加")) {
            return findAmount(raw);
        }
        return null;
    }

    private static final Pattern INVALID_AMOUNT_PREFIX = Pattern.compile(
            "(?:尾号|卡号|账号|账户号|订单号|交易单号|商户单号|流水号|单号|编号|余额|剩余|可用|限额|额度|授信|第)[:：\\s*为约共达近有]*(?:(?:人民币|RMB|CNY|￥|¥)\\s*)?$");

    private static boolean isInvalidAmountContext(String raw, int numStart, int numEnd) {
        String before = raw.substring(Math.max(0, numStart - 16), numStart);
        String after = raw.substring(numEnd, Math.min(raw.length(), numEnd + 4));
        if (INVALID_AMOUNT_PREFIX.matcher(before).find()) {
            return true;
        }
        if (after.length() > 0) {
            char next = after.charAt(0);
            if (next == '年' || next == '月' || next == '日' || next == '时' || next == '分'
                    || next == '秒' || next == '号' || next == '笔' || next == '期'
                    || next == '克' || next == 'g' || next == 'G' || next == '%' || next == '％'
                    || next == '-' || next == '/' || next == ':') {
                return true;
            }
        }
        return false;
    }

    private static Long centsFromGroups(String integerPart, String fractionPart) {
        String integer = integerPart.replace(",", "");
        if (integer.length() > 10) {
            return null;
        }
        String fraction = fractionPart == null ? "00" : fractionPart;
        if (fraction.length() == 1) {
            fraction = fraction + "0";
        }
        try {
            BigDecimal yuan = new BigDecimal(integer + "." + fraction);
            long cents = yuan.movePointRight(2).longValueExact();
            if (cents < 0 || cents > 100_000_000_000L) {
                return null;
            }
            return cents;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static String findMerchant(String raw, String title) {
        Matcher label = MERCHANT_LABEL.matcher(raw);
        if (label.find()) {
            String candidate = cleanMerchant(label.group(1));
            if (candidate.length() >= 2) return candidate;
        }
        Matcher payTo = MERCHANT_PAY_TO.matcher(raw);
        if (payTo.find()) {
            String candidate = cleanMerchant(payTo.group(1));
            if (candidate.length() >= 2) return candidate;
        }
        Matcher atShop = MERCHANT_AT_SHOP.matcher(raw);
        if (atShop.find()) {
            String candidate = cleanMerchant(atShop.group(1));
            if (candidate.length() >= 2 && !containsAny(candidate, "微信", "支付宝", "银行", "借记卡", "信用卡", "储蓄卡", "账户")) {
                return candidate;
            }
        }
        // A platform or bank name is not a merchant.
        return "";
    }

    private static String cleanMerchant(String merchant) {
        if (merchant == null) return "";
        return merchant.split("(?:支付方式|付款方式|支付金额|付款金额|交易单号|商户单号|订单号|支付成功|付款成功|交易时间|实付|合计|￥|¥|\\d+(?:\\.\\d{1,2})?元)", 2)[0]
                .replaceAll("[：:，,。\\s]+$", "").replaceAll("\\s+", " ").trim();
    }

    private static String findTaobaoTitle(String raw) {
        Matcher matcher = TAOBAO_SUCCESS_TITLE.matcher(raw);
        if (matcher.find()) {
            return cleanMerchant(matcher.group(1));
        }
        return "";
    }

    private static String findTransitMerchant(String raw) {
        if (raw == null) {
            return "";
        }
        if (raw.contains("地铁")) return "地铁";
        if (raw.contains("公交")) return "公交";
        if (raw.contains("充值")) return "地铁卡充值";
        return "长安通";
    }

    private static String sourceName(String packageName) {
        return sourceName(packageName, "");
    }

    private static String sourceName(String packageName, String raw) {
        if (isTransitCardNotification(packageName, raw)) {
            return "长安通互联互通卡";
        }
        if (packageName == null) packageName = "";
        switch (packageName) {
            case "com.tencent.mm":
                return "微信";
            case "com.eg.android.AlipayGphone":
                return "支付宝";
            case "com.taobao.taobao":
                return "淘宝";
            case "com.unionpay":
                return "云闪付";
            case "com.mipay.wallet":
            case "com.miui.tsmclient":
                return "小米钱包";
            case "com.jingdong.app.mall":
                return "京东";
            case "com.sankuai.meituan":
            case "com.sankuai.meituan.takeoutnew":
                return "美团";
            case "me.ele":
                return "饿了么";
            case "com.xunmeng.pinduoduo":
                return "拼多多";
            case "com.sdu.didi.psnger":
                return "滴滴出行";
            case "com.chinamworld.main":
                return containsAny(raw, "建设银行", "建行") ? "建设银行" : "中国银行";
            case "com.chinamworld.bocmbci":
                return "中国银行";
            case "com.bankcomm.Bankcomm":
                return "交通银行";
            case "cmb.pb":
                return "招商银行";
            case "com.czbank.mbank":
                return "浙商银行";
            case "com.icbc":
                return "工商银行";
            case "com.android.bankabc":
                return "农业银行";
            case "com.yitong.mbank.psbc":
                return "邮储银行";
            case "com.ecitic.bank.mobile":
                return "中信银行";
            case "cn.com.spdb.mobilebank.per":
                return "浦发银行";
            case "com.pingan.paces.ccms":
                return "平安银行";
            case "com.cib.cibmb":
                return "兴业银行";
            case "cn.com.cmbc.newmbank":
            case "com.cmbc.cn.webapp":
                return "民生银行";
            case "com.cebbank.mobile.cemb":
                return "光大银行";
            case "com.cgbchina.xpt":
                return "广发银行";
            case "com.jd.jrapp":
                return isGoldTradeNotice(raw) ? "浙商银行" : "京东金融";
            default:
                if (containsAny(raw, "中国银行", "中行")) return "中国银行";
                if (containsAny(raw, "交通银行", "交行")) return "交通银行";
                if (containsAny(raw, "招商银行", "招行")) return "招商银行";
                if (containsAny(raw, "浙商银行")) return "浙商银行";
                if (containsAny(raw, "工商银行", "工行")) return "工商银行";
                if (containsAny(raw, "农业银行", "农行")) return "农业银行";
                if (containsAny(raw, "建设银行", "建行")) return "建设银行";
                if (containsAny(raw, "邮储银行", "邮政储蓄")) return "邮储银行";
                if (containsAny(raw, "中信银行")) return "中信银行";
                if (containsAny(raw, "浦发银行")) return "浦发银行";
                if (containsAny(raw, "平安银行")) return "平安银行";
                if (containsAny(raw, "兴业银行")) return "兴业银行";
                if (containsAny(raw, "民生银行")) return "民生银行";
                if (containsAny(raw, "光大银行")) return "光大银行";
                if (containsAny(raw, "广发银行")) return "广发银行";
                if (isGoldTradeNotice(raw)) {
                    return "浙商银行";
                }
                return packageName;
        }
    }

    static boolean isWatchedOrBankLike(String packageName, String rawText) {
        String raw = rawText == null ? "" : rawText;
        if (isDeviceOrSystemNotice(packageName, raw)) {
            return false;
        }
        if (isObservedThirdPartyFinanceNotice(packageName, raw) || isFailedGoldNotice(raw)) {
            return false;
        }
        if (isPromotionalOrQuotaNotice(raw) && !isGoldTradeNotice(raw) && !isTransitCardNotification(packageName, raw)) {
            return false;
        }
        if (isMerchantAppPackage(packageName)) {
            return isExplicitMerchantPaymentOrRefund(raw);
        }
        return WATCHED_PACKAGES.contains(packageName) || looksLikeBankMovement(raw) || isTransitCardNotification(packageName, raw);
    }

    static boolean looksPaymentRelated(String rawText) {
        if (rawText == null || rawText.isEmpty()) return false;
        return containsAny(rawText, "支付", "付款", "消费", "扣款", "入账", "到账", "收款",
                "退款", "退回", "转账", "动账", "账户变动", "银行卡", "借记卡", "买金", "卖金", "积存金", "长安通");
    }

    static String sourceNameForPackage(String packageName) {
        return sourceName(packageName);
    }

    static String rawText(StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null) {
            return "";
        }
        Notification notification = sbn.getNotification();
        Bundle extras = notification.extras;
        String title = valueOf(extras, Notification.EXTRA_TITLE);
        String text = valueOf(extras, Notification.EXTRA_TEXT);
        String bigText = valueOf(extras, Notification.EXTRA_BIG_TEXT);
        String subText = valueOf(extras, Notification.EXTRA_SUB_TEXT);
        String lines = linesOf(extras);
        return normalize(title + " " + text + " " + bigText + " " + subText + " " + lines);
    }

    private static String valueOf(Bundle extras, String key) {
        if (extras == null) {
            return "";
        }
        Object value = extras.get(key);
        return value == null ? "" : String.valueOf(value);
    }

    private static String linesOf(Bundle extras) {
        if (extras == null) {
            return "";
        }
        CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines == null || lines.length == 0) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        for (CharSequence line : lines) {
            if (line != null) {
                builder.append(' ').append(line);
            }
        }
        return builder.toString();
    }

    private static String normalize(String value) {
        return value == null ? "" : value.replace('\n', ' ').replaceAll("\\s+", " ").trim();
    }

    static String formatMoney(long cents) {
        return String.format(Locale.CHINA, "%.2f", cents / 100.0);
    }
}
