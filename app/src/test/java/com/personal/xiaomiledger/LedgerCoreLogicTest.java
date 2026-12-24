package com.personal.xiaomiledger;

import org.junit.Test;
import java.util.Calendar;
import java.util.HashSet;
import static org.junit.Assert.*;

public class LedgerCoreLogicTest {

    @Test
    public void detectBankType_handlesTransferOutWithArrivalWordsAsExpense() {
        assertEquals("expense", PaymentParser.detectBankType("招商银行 支出1000.00元 转入余额宝"));
        assertEquals("expense", PaymentParser.detectBankType("中国银行 跨行转出5000.00元，预计实时到账"));
        assertEquals("expense", PaymentParser.detectBankType("招商银行 支出2000.00元 转入他行"));
        assertEquals("expense", PaymentParser.detectBankType("中国银行 您尾号1234借记卡支出1000.00元 存入余额宝"));
        assertEquals("expense", PaymentParser.detectBankType("中国银行 快捷支付35.00元 收款方招商银行"));
    }

    @Test
    public void detectBankType_handlesRealBankInflowsAndRefunds() {
        assertEquals("income", PaymentParser.detectBankType("招商银行 尾号1234借记卡收入500.00元"));
        assertEquals("income", PaymentParser.detectBankType("招商银行 入账1000.00元 支付宝提现"));
        assertEquals("income", PaymentParser.detectBankType("中国银行 收到跨行转账500.00元 付款人张三"));
        assertEquals("income", PaymentParser.detectBankType("中国银行 转入500.00元 付款人张三"));
        assertEquals("income", PaymentParser.detectBankType("招商银行 动账提醒：您尾号1234账户到账500.00元"));
        assertEquals("income", PaymentParser.detectBankType("中国银行 您尾号5678账户实时到账888.00元"));
        assertEquals("refund", PaymentParser.detectBankType("招商银行 退款到账68.80元"));
    }

    @Test
    public void ccbPackageMapsToConstructionBank() {
        assertEquals("建设银行", PaymentParser.sourceNameForPackage("com.chinamworld.main"));
        assertEquals("中国银行", PaymentParser.sourceNameForPackage("com.chinamworld.bocmbci"));
    }

    @Test
    public void smartTextBillParser_preservesDateTransferAndMerchant() {
        Calendar cal = Calendar.getInstance();
        cal.set(2026, Calendar.DECEMBER, 8, 18, 0, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long now = cal.getTimeInMillis();

        // 昨天自然语言支出（带银行名 + 支出关键词，不应被 SMS 解析器抢跑丢日期和商户）
        SmartTextBillParser.ParsedBill milkTea = SmartTextBillParser.parse(null, null, "昨天招行支出 30.5 奶茶", now);
        assertTrue(milkTea.valid);
        assertEquals("expense", milkTea.type);
        assertEquals(3050L, milkTea.amountCents);
        assertEquals("招商银行", milkTea.accountName);
        assertTrue(milkTea.merchant.contains("奶茶"));
        Calendar milkCal = Calendar.getInstance();
        milkCal.setTimeInMillis(milkTea.occurredAt);
        assertEquals(7, milkCal.get(Calendar.DAY_OF_MONTH));

        // 昨天跨行转账
        SmartTextBillParser.ParsedBill bankTransfer = SmartTextBillParser.parse(null, null, "昨天中行转出到招行 2000.00", now);
        assertTrue(bankTransfer.valid);
        assertEquals("transfer", bankTransfer.type);
        assertEquals("中国银行", bankTransfer.accountName);
        assertEquals("招商银行", bankTransfer.targetAccountName);
        assertEquals(200000L, bankTransfer.amountCents);
        Calendar trCal = Calendar.getInstance();
        trCal.setTimeInMillis(bankTransfer.occurredAt);
        assertEquals(7, trCal.get(Calendar.DAY_OF_MONTH));

        // 转入余额宝
        SmartTextBillParser.ParsedBill yuebaoTopUp = SmartTextBillParser.parse(null, null, "招行转入余额宝 1000.00", now);
        assertTrue(yuebaoTopUp.valid);
        assertEquals("transfer", yuebaoTopUp.type);
        assertEquals("招商银行", yuebaoTopUp.accountName);
        assertEquals(TransactionStore.ALIPAY_BALANCE_ACCOUNT, yuebaoTopUp.targetAccountName);
        assertEquals(100000L, yuebaoTopUp.amountCents);

        // 建行口语简称（21家银行覆盖）
        SmartTextBillParser.ParsedBill ccbSalary = SmartTextBillParser.parse(null, null, "前天建行收到工资 8500", now);
        assertTrue(ccbSalary.valid);
        assertEquals("income", ccbSalary.type);
        assertEquals("建设银行", ccbSalary.accountName);
        assertEquals(850000L, ccbSalary.amountCents);
        Calendar salCal = Calendar.getInstance();
        salCal.setTimeInMillis(ccbSalary.occurredAt);
        assertEquals(6, salCal.get(Calendar.DAY_OF_MONTH));

        // 完整粘贴的银行短信仍走 SMS 通知解析器
        SmartTextBillParser.ParsedBill sms = SmartTextBillParser.parse(null, null,
                "【招商银行】您尾号1234借记卡于12月08日快捷支付人民币32.50元，余额1000.00元", now);
        assertTrue(sms.valid);
        assertEquals("expense", sms.type);
        assertEquals(3250L, sms.amountCents);
        assertEquals("招商银行", sms.accountName);
    }

    @Test
    public void goldHelpersAndMoneyFundTemplate_workAsExpected() {
        Transaction linkedProfit = new Transaction();
        linkedProfit.notificationKey = "gold:profit:456";
        assertTrue(TransactionStore.isGoldProfitTransaction(linkedProfit));
        assertEquals(456L, TransactionStore.goldParentSellTxId(linkedProfit));

        Transaction manualProfit = new Transaction();
        manualProfit.notificationKey = "gold:profit:manual:1:170000:2";
        assertTrue(TransactionStore.isGoldProfitTransaction(manualProfit));
        assertEquals(-1L, TransactionStore.goldParentSellTxId(manualProfit));

        assertTrue(TransactionStore.isDerivedInvestmentAccount("黄金交易池"));
        assertTrue(TransactionStore.isDerivedInvestmentAccount("京东基金"));
        assertTrue(TransactionStore.isDerivedInvestmentAccount("京东黄金"));
        assertFalse(TransactionStore.isDerivedInvestmentAccount("浙商银行"));

        assertEquals(2550L, TransactionStore.parseAdjustmentSignedDelta("平账：100.00 -> 125.50"));
        assertEquals(-2000L, TransactionStore.parseAdjustmentSignedDelta("平账：100.00 -> 80.00"));

        assertEquals(2.0, AutoSaveManager.extractExplicitGoldGrams("浙商黄金 买金 2g"), 0.0001);
        assertEquals(0.5, AutoSaveManager.extractExplicitGoldGrams("卖金 0.5克"), 0.0001);

        assertEquals("https://api.example.com?PageSize=15&code={code}",
                InvestmentQuoteClient.moneyFundTemplate("https://api.example.com?PageSize=1&code={code}"));
    }

    @Test
    public void goldLotMatching_computesExactMatchedCostAndRealizedProfit() {
        java.util.List<TransactionStore.GoldLot> lots = new java.util.ArrayList<>();
        TransactionStore.GoldLot lot1 = new TransactionStore.GoldLot(2.0, 800.0, 1000L, "买入1");
        lot1.id = 101L;
        TransactionStore.GoldLot lot2 = new TransactionStore.GoldLot(3.0, 850.0, 2000L, "买入2");
        lot2.id = 102L;
        lots.add(lot2);
        lots.add(lot1);

        // 1) 自动匹配最低价单笔：卖出 2.5g，应先核销 2g@800 + 0.5g@850 = 2025.00元
        TransactionStore.GoldDeductionResult autoDed = TransactionStore.deductGoldLots(lots, 2.5, 0L);
        assertTrue(autoDed.ok);
        assertEquals(202500L, autoDed.matchedCostCents);
        assertEquals(1, lots.size());
        assertEquals(2.5, lots.get(0).grams, 0.0001);
        assertEquals(850.0, lots.get(0).unitPrice, 0.0001);

        // 假设实收 2200.00 元，则平仓净利润 = +175.00 元
        assertEquals(17500L, 220000L - autoDed.matchedCostCents);

        // 2) 指定优先平仓单笔：新增一笔更低价 1g@780，但显式指定平仓 lot2 (id=102, 850/g)
        TransactionStore.GoldLot lot3 = new TransactionStore.GoldLot(1.0, 780.0, 3000L, "买入3");
        lot3.id = 103L;
        lots.add(lot3);
        TransactionStore.GoldDeductionResult prefDed = TransactionStore.deductGoldLots(lots, 1.0, 102L);
        assertTrue(prefDed.ok);
        assertEquals(85000L, prefDed.matchedCostCents);
        // 卖出 1g 实收 830.00 元 -> 亏损 -20.00 元
        assertEquals(-2000L, 83000L - prefDed.matchedCostCents);

        // 3) 超卖拦截：当前剩余 1.5g + 1.0g = 2.5g，卖出 3.0g 必须返回 ok=false
        TransactionStore.GoldDeductionResult overSell = TransactionStore.deductGoldLots(lots, 3.0, 0L);
        assertFalse(overSell.ok);
    }

    @Test
    public void smartPurposePredictor_separatesIncomeAndExpenseDirection() {
        Transaction incomeTx = new Transaction();
        incomeTx.type = "income";
        incomeTx.amountCents = 5000L;
        incomeTx.merchant = "瑞幸咖啡";
        incomeTx.rawText = "瑞幸咖啡 转账收入 50.00元";
        java.util.List<SmartPurposePredictor.PurposeSuggestion> incList =
                SmartPurposePredictor.predict(null, null, incomeTx);
        assertFalse(incList.isEmpty());
        for (SmartPurposePredictor.PurposeSuggestion s : incList) {
            assertNotEquals("饮品", s.tag);
            assertNotEquals("午餐", s.tag);
        }

        Transaction expenseTx = new Transaction();
        expenseTx.type = "expense";
        expenseTx.amountCents = 1800L;
        expenseTx.merchant = "瑞幸咖啡";
        expenseTx.rawText = "微信支付 瑞幸咖啡 18.00元";
        java.util.List<SmartPurposePredictor.PurposeSuggestion> expList =
                SmartPurposePredictor.predict(null, null, expenseTx);
        assertFalse(expList.isEmpty());
        assertEquals("饮品", expList.get(0).tag);
    }

    @Test
    public void recentPaymentGate_channelUsesResolvedBankAndSeparatesSmsFromApp() {
        ParsedPayment appPay = new ParsedPayment();
        appPay.sourcePackage = "com.chinamworld.bocmbci";
        appPay.sourceApp = "中国银行";
        appPay.notificationKey = "notify:boc:1";

        ParsedPayment smsPay = new ParsedPayment();
        smsPay.sourcePackage = "com.android.mms";
        smsPay.sourceApp = "银行短信";
        smsPay.notificationKey = "notify:mms:1";

        assertEquals("bank_app:中国银行", RecentPaymentGate.channel(appPay, "中国银行"));
        assertEquals("bank_sms:中国银行", RecentPaymentGate.channel(smsPay, "中国银行"));
        assertNotEquals(
                RecentPaymentGate.channel(appPay, "中国银行"),
                RecentPaymentGate.channel(smsPay, "中国银行"));
    }

    @Test
    public void transferCompatibility_blocksConsumptionSmsAndUnrelatedZeroAmountIncome() {
        Transaction bankToYuebao = new Transaction();
        bankToYuebao.type = "transfer";
        bankToYuebao.accountName = "招商银行";
        bankToYuebao.targetAccountName = TransactionStore.ALIPAY_BALANCE_ACCOUNT;
        bankToYuebao.amountCents = 10000L;
        bankToYuebao.rawText = "支付宝 转入余额宝成功 100.00元 招商银行";

        ParsedPayment starbucksSms = new ParsedPayment();
        starbucksSms.type = "expense";
        starbucksSms.amountCents = 10000L;
        starbucksSms.sourcePackage = "com.android.mms";
        starbucksSms.sourceApp = "招商银行";
        starbucksSms.merchant = "星巴克";
        starbucksSms.rawText = "【招商银行】您尾号1234在星巴克消费人民币100.00元";
        assertTrue(AutoSaveManager.isIncompatibleWithTransfer(bankToYuebao, true, starbucksSms));

        ParsedPayment matchingYuebaoSms = new ParsedPayment();
        matchingYuebaoSms.type = "expense";
        matchingYuebaoSms.amountCents = 10000L;
        matchingYuebaoSms.sourcePackage = "com.android.mms";
        matchingYuebaoSms.sourceApp = "招商银行";
        matchingYuebaoSms.merchant = "";
        matchingYuebaoSms.rawText = "【招商银行】您尾号1234支付宝快捷支付支出人民币100.00元";
        assertFalse(AutoSaveManager.isIncompatibleWithTransfer(bankToYuebao, true, matchingYuebaoSms));

        Transaction bankToBank = new Transaction();
        bankToBank.type = "transfer";
        bankToBank.accountName = "招商银行";
        bankToBank.targetAccountName = "建设银行";
        bankToBank.amountCents = 10000L;
        bankToBank.rawText = "招商银行 跨行转出100.00元至建设银行";
        assertTrue(AutoSaveManager.isIncompatibleWithTransfer(bankToBank, true, matchingYuebaoSms));

        // 0 金额无关入账提醒（未指明支付宝/提现/网联渠道或明确工资入账）不应错配给支付宝提现
        assertFalse(RecentPaymentGate.bankCompatibleWithWalletTransfer(
                "建设银行：您尾号1234账户有一笔入账提醒，点击查看", "支付宝", "余额宝提现 100.00元", "建设银行"));
        assertFalse(RecentPaymentGate.bankCompatibleWithWalletTransfer(
                "建设银行：您尾号1234账户收到一笔工资入账", "支付宝", "余额宝提现 100.00元", "建设银行"));
        // 纯隐私通用动账提示（中行“借记卡动账提醒”）和明确带支付宝/提现字样的零额提醒允许配对
        assertTrue(RecentPaymentGate.bankCompatibleWithWalletTransfer(
                "中国银行 您有1条消息 借记卡动账提醒", "支付宝", "余额宝提现 100.00元", "中国银行"));
        assertTrue(RecentPaymentGate.bankCompatibleWithWalletTransfer(
                "招商银行：您尾号1234账户收到一笔支付宝提现入账", "支付宝", "余额宝提现 100.00元", "招商银行"));
    }

    @Test
    public void unionPayWithDiscountAndChinaBank_parsesActualPaidAmountMerchantAndFuses() {
        String detailScreen = "银联交易详情 西安电子科技大学 -¥14.00 优惠信息 银联优惠-¥1.00 "
                + "卡号 中国银行银联储蓄卡[0722] 交易时间 2026-12-11 12:04:58 订单金额 ¥15.00 "
                + "交易渠道 云闪付APP 交易类别 消费 分类 医疗教育-教育学费 受理网络 银联 点击展开更多 余额查询";

        assertTrue(PaymentParser.isWatchedOrBankLike("com.unionpay", detailScreen));
        ParsedPayment parsed = PaymentParser.parseRawText("com.unionpay", detailScreen, 1796961900000L);
        assertNotNull(parsed);
        assertEquals("expense", parsed.type);
        assertEquals(1400L, parsed.amountCents);
        assertEquals("云闪付", parsed.sourceApp);
        assertEquals("西安电子科技大学", parsed.merchant);
        assertEquals("中国银行", ClassificationRules.inferAccount(parsed.rawText, parsed.sourceApp));

        // 即使优惠金额排在实付金额前面，也必须跳过优惠金额并取真实实付 ¥14.00
        String promoBeforeActual = "付款成功 银联优惠-¥1.00 实付 -¥14.00 订单金额 ¥15.00 中国银行储蓄卡(0722) 点击查看详情";
        ParsedPayment promoParsed = PaymentParser.parseRawText("com.unionpay", promoBeforeActual, 1796961900000L);
        assertNotNull(promoParsed);
        assertEquals(1400L, promoParsed.amountCents);
        assertEquals("中国银行", ClassificationRules.inferAccount(promoParsed.rawText, promoParsed.sourceApp));

        // 仅有订单金额无单独实付金额时仍可正确回退到订单金额
        ParsedPayment orderOnly = PaymentParser.parseRawText("com.unionpay", "支付成功 订单金额 ¥15.00 中国银行借记卡", 1796961900000L);
        assertNotNull(orderOnly);
        assertEquals(1500L, orderOnly.amountCents);

        // 仅刚完成 90 秒内的银联交易详情页允许无障碍入账，3 小时后翻看历史账单绝不重复触发
        Calendar freshCal = Calendar.getInstance();
        freshCal.set(2026, Calendar.DECEMBER, 11, 12, 5, 10);
        freshCal.set(Calendar.MILLISECOND, 0);
        assertTrue(PaymentAccessibilityService.isFreshUnionPayDetailScreen(detailScreen, freshCal.getTimeInMillis()));

        Calendar staleCal = Calendar.getInstance();
        staleCal.set(2026, Calendar.DECEMBER, 11, 15, 34, 0);
        staleCal.set(Calendar.MILLISECOND, 0);
        assertFalse(PaymentAccessibilityService.isFreshUnionPayDetailScreen(detailScreen, staleCal.getTimeInMillis()));

        // 云闪付消费与后续到达的中国银行“云闪付消费”短信应跨源融合为一笔，同时不误融微信消费
        Transaction priorUnionPay = new Transaction();
        priorUnionPay.id = 88L;
        priorUnionPay.type = "expense";
        priorUnionPay.amountCents = 1400L;
        priorUnionPay.sourceApp = "云闪付";
        priorUnionPay.accountName = "中国银行";
        priorUnionPay.merchant = "西安电子科技大学";
        priorUnionPay.rawText = detailScreen;
        priorUnionPay.occurredAt = 1796961900000L;

        Transaction incomingBocSms = new Transaction();
        incomingBocSms.type = "expense";
        incomingBocSms.amountCents = 1400L;
        incomingBocSms.sourceApp = "中国银行";
        incomingBocSms.accountName = "中国银行";
        incomingBocSms.rawText = "【中国银行】您尾号0722借记卡通过云闪付消费人民币14.00元";
        incomingBocSms.occurredAt = 1796961908000L;

        ParsedPayment bocSmsPay = new ParsedPayment();
        bocSmsPay.type = "expense";
        bocSmsPay.amountCents = 1400L;
        bocSmsPay.sourcePackage = "com.android.mms";
        bocSmsPay.sourceApp = "中国银行";
        bocSmsPay.rawText = incomingBocSms.rawText;
        bocSmsPay.occurredAt = incomingBocSms.occurredAt;

        assertNotNull(RecentPaymentGate.evaluateFusionCandidate(
                priorUnionPay, incomingBocSms, bocSmsPay, java.util.Collections.<String>emptySet(), false));
        assertTrue(RecentPaymentGate.bankMentionsOtherPlatform(incomingBocSms.rawText, "微信"));
        assertFalse(RecentPaymentGate.bankMentionsOtherPlatform(incomingBocSms.rawText, "云闪付"));
    }

    @Test
    public void wechatAndAlipayFriendTransfers_captureOutgoingExpenseAndGuardIncomingOrOldScreens() {
        // 1) 微信给朋友转账实时完成页（不含银行卡名，靠支付确认弹窗/中行0额动账配对）
        String wechatWaitScreen = "待 张三 确认收款 ¥88.00 1天内朋友未确认，将退还给你 完成";
        assertTrue(PaymentAccessibilityService.looksLikeWechatFriendTransferResult(wechatWaitScreen));
        ParsedPayment wechatOut = PaymentParser.parseRawText("com.tencent.mm", wechatWaitScreen, 1796992665000L);
        assertNotNull(wechatOut);
        assertEquals("expense", wechatOut.type);
        assertEquals(8800L, wechatOut.amountCents);
        assertEquals("张三", wechatOut.merchant);

        // 1b) 实机 16:03 截图原文：“支付成功 待谢姐确认收款 ¥ 0.01 完成”
        String realShot = "支付成功 待谢姐确认收款 ¥ 0.01 完成";
        assertTrue(PaymentAccessibilityService.looksLikeWechatFriendTransferResult(realShot));
        ParsedPayment realShotOut = PaymentParser.parseRawText("com.tencent.mm", realShot, 1797149024544L);
        assertNotNull(realShotOut);
        assertEquals("expense", realShotOut.type);
        assertEquals(1L, realShotOut.amountCents);
        assertEquals("谢姐", realShotOut.merchant);

        // 2) 带延迟到账提示（“确认收款后预计2小时内到账”）的微信向外转账必须仍是支出，绝不能误判为收入或退款
        String wechatDelayedOut = "待 李四 确认收款 ¥200.00 朋友确认收款后预计2小时内到账 1天内朋友未确认，将退还给你 完成";
        assertTrue(PaymentAccessibilityService.looksLikeWechatFriendTransferResult(wechatDelayedOut));
        ParsedPayment delayedParsed = PaymentParser.parseRawText("com.tencent.mm", wechatDelayedOut, 1796992665000L);
        assertNotNull(delayedParsed);
        assertEquals("expense", delayedParsed.type);
        assertEquals(20000L, delayedParsed.amountCents);
        assertEquals("李四", delayedParsed.merchant);

        // 3) 支付密码确认弹窗：绝不走 parseRawText 直接落库，但 parsePaymentPreviewContext 可缓存银行卡与金额
        String passwordSheet = "请输入支付密码 向 张三 转账 ¥88.00 付款方式 中国银行储蓄卡(0722)";
        assertFalse(PaymentAccessibilityService.looksLikeWechatFriendTransferResult(passwordSheet));
        assertNull(PaymentParser.parseRawText("com.tencent.mm", passwordSheet, 1796992660000L));
        ParsedPayment preview = PaymentParser.parsePaymentPreviewContext("com.tencent.mm", passwordSheet, 1796992660000L);
        assertNotNull(preview);
        assertEquals("expense", preview.type);
        assertEquals(8800L, preview.amountCents);
        assertEquals("张三", preview.merchant);
        assertEquals("中国银行", ClassificationRules.inferAccount(preview.rawText, preview.sourceApp));

        // 4) 好友转给你但尚未确认的页面、历史转账详情页、聊天窗口均严禁触发结果页记账
        assertFalse(PaymentAccessibilityService.looksLikeWechatFriendTransferResult(
                "待你收款 ¥88.00 确认收款 1天内未确认，将退还给对方 转账时间 2026年12月11日 20:30:00"));
        assertFalse(PaymentAccessibilityService.looksLikeWechatFriendTransferResult(
                "待 张三 确认收款 ¥88.00 转账时间 2026年12月11日 20:30:00 提醒对方收款"));
        assertFalse(PaymentAccessibilityService.looksLikeWechatFriendTransferResult(
                "按住 说话 表情 更多功能按钮 你发起了一笔转账 ¥88.00"));

        // 5) 好友转账自己点确认收款后仍是收入
        ParsedPayment received = PaymentParser.parseRawText("com.tencent.mm", "你已收款 ¥88.00 资金已存入零钱", 1796992670000L);
        assertNotNull(received);
        assertEquals("income", received.type);
        assertEquals(8800L, received.amountCents);

        // 6) 支付宝给朋友转账完成页同样正确识别为支出（含预计实时到账也不翻转）
        ParsedPayment alipayOut = PaymentParser.parseRawText("com.eg.android.AlipayGphone",
                "转账成功 ¥150.00 收款方 王五 付款方式 中国银行储蓄卡(0722) 预计实时到账 完成", 1796992675000L);
        assertNotNull(alipayOut);
        assertEquals("expense", alipayOut.type);
        assertEquals(15000L, alipayOut.amountCents);
        assertEquals("王五", alipayOut.merchant);
        assertEquals("中国银行", ClassificationRules.inferAccount(alipayOut.rawText, alipayOut.sourceApp));
    }

    @Test
    public void transferAndRedPacketLifecycle_allEightScenariosWorkCleanly() {
        // 场景1：对方接收转账 / 领取红包的状态回执绝不能误记成自己收入或二次支出
        assertNull(PaymentParser.parseRawText("com.tencent.mm", "张三对方已收款 ¥88.00", 1796993000000L));
        assertNull(PaymentParser.parseRawText("com.tencent.mm", "微信转账 已被接收 ¥88.00", 1796993000000L));
        assertNull(PaymentParser.parseRawText("com.tencent.mm", "张三领取了你的红包 ¥50.00", 1796993000000L));

        // 场景2：微信（银行卡）转账被对方退回 / 24h过期退还（含“未确认”和“退还”）
        ParsedPayment bankTransferReturned = PaymentParser.parseRawText("com.tencent.mm",
                "微信支付 转账过期退还通知 超过24小时未确认收款，已退还 ¥100.00 至中国银行", 1796993100000L);
        assertNotNull(bankTransferReturned);
        assertEquals("refund", bankTransferReturned.type);
        assertEquals(10000L, bankTransferReturned.amountCents);
        assertEquals("中国银行", ClassificationRules.inferAccount(bankTransferReturned.rawText, bankTransferReturned.sourceApp));

        ParsedPayment origRouteReturn = PaymentParser.parseRawText("com.tencent.mm",
                "微信支付 转账退还 ¥100.00 已被对方退还，资金已原路退回", 1796993100000L);
        assertNotNull(origRouteReturn);
        assertEquals("refund", origRouteReturn.type);
        assertEquals(10000L, origRouteReturn.amountCents);

        // 场景3 & 8：微信零钱转账退回 / 红包24h未领自动退回零钱
        ParsedPayment walletTransferReturn = PaymentParser.parseRawText("com.tencent.mm",
                "微信支付 转账退还通知 ¥66.00 已退还至零钱", 1796993200000L);
        assertNotNull(walletTransferReturn);
        assertEquals("refund", walletTransferReturn.type);
        assertEquals(6600L, walletTransferReturn.amountCents);
        assertEquals("微信零钱", ClassificationRules.inferAccount(walletTransferReturn.rawText, walletTransferReturn.sourceApp));

        ParsedPayment redPacketAutoReturn = PaymentParser.parseRawText("com.tencent.mm",
                "微信支付 红包退还通知 超过24小时未被领取，已自动退回零钱 ¥50.00", 1796993300000L);
        assertNotNull(redPacketAutoReturn);
        assertEquals("refund", redPacketAutoReturn.type);
        assertEquals(5000L, redPacketAutoReturn.amountCents);
        assertEquals("微信零钱", ClassificationRules.inferAccount(redPacketAutoReturn.rawText, redPacketAutoReturn.sourceApp));

        // 场景4：各银行 App 直接转账给个人 -> 支出（含“转出人民币/支出人民币/入账人民币”防误删）
        assertEquals("expense", PaymentParser.detectBankType("【招商银行】您尾号1234账户转出人民币500.00元，收款人张三，预计实时到账"));
        assertEquals("expense", PaymentParser.detectBankType("【工商银行】您尾号1234借记卡支出人民币300.00元"));
        assertEquals("income", PaymentParser.detectBankType("【招商银行】您尾号1234账户入账人民币500.00元，付款人李四"));
        assertEquals("expense", PaymentParser.detectBankType("【交通银行】您尾号5678借记卡转账支出200.00元"));

        // 场景5 & 7：微信发红包状态机（群普通红包总金额、零钱发红包成功、银行卡发红包成功、取消防误触、FLAG_SECURE气泡+1）
        assertEquals(Long.valueOf(5000L), PaymentParser.extractWechatRedPacketDraftAmount(
                "发红包 普通红包 红包个数 5 个 单个金额 10.00 元 ¥50.00 塞钱进红包"));

        PaymentAccessibilityService.RedPacketTracker tracker = new PaymentAccessibilityService.RedPacketTracker();
        long t = 1796994000000L;
        // 零钱发红包成功路径：聊天 -> 发红包 -> 密码确认弹窗(零钱) -> 直接回聊天出现红包气泡
        assertNull(tracker.onWechatScreen("按住 说话 表情 更多功能按钮 你好", t));
        assertNull(tracker.onWechatScreen("发红包 单个金额 50.00 元 ¥50.00 塞钱进红包", t + 2000));
        assertNull(tracker.onWechatScreen("请输入支付密码 微信红包 ¥50.00 付款方式 零钱", t + 4000));
        PaymentAccessibilityService.RedPacketTracker.RedPacketEvent walletRp =
                tracker.onWechatScreen("按住 说话 表情 更多功能按钮 恭喜发财，大吉大利 微信红包", t + 6000);
        assertNotNull(walletRp);
        assertEquals(5000L, walletRp.amountCents);
        assertEquals("微信零钱", walletRp.accountHint);

        // 取消路径：密码弹窗点取消退回编辑页再返回聊天 -> 绝不误触发
        assertNull(tracker.onWechatScreen("发红包 金额 20.00 元 ¥20.00 塞钱进红包", t + 10000));
        assertNull(tracker.onWechatScreen("请输入支付密码 微信红包 ¥20.00 付款方式 中国银行储蓄卡(0722)", t + 12000));
        assertNull(tracker.onWechatScreen("发红包 金额 20.00 元 ¥20.00 塞钱进红包", t + 13000));
        assertNull(tracker.onWechatScreen("按住 说话 表情 更多功能按钮 恭喜发财，大吉大利 微信红包", t + 15000));

        // 银行卡发红包 + FLAG_SECURE（无确认弹窗文本，但聊天红包气泡数从 1 增至 2）
        assertNull(tracker.onWechatScreen("发红包 金额 100.00 元 ¥100.00 塞钱进红包", t + 20000));
        PaymentAccessibilityService.RedPacketTracker.RedPacketEvent secureRp =
                tracker.onWechatScreen("按住 说话 表情 更多功能按钮 微信红包 恭喜发财 微信红包", t + 25000);
        assertNotNull(secureRp);
        assertEquals(10000L, secureRp.amountCents);
        assertEquals("", secureRp.accountHint);

        // 点开微信退款到账详情页：48小时内允许补录，历史旧单拒绝
        Calendar nowCal = Calendar.getInstance();
        nowCal.set(2026, Calendar.DECEMBER, 11, 21, 0, 0);
        assertTrue(PaymentAccessibilityService.looksLikeWechatRefundResult(
                "退款到账通知 退款金额 ¥100.00 退回零钱 退款时间 2026-12-11 20:00:00", nowCal.getTimeInMillis()));
        assertFalse(PaymentAccessibilityService.looksLikeWechatRefundResult(
                "退款到账通知 退款金额 ¥100.00 退回零钱 退款时间 2026-11-01 10:00:00", nowCal.getTimeInMillis()));

        // v0.5.16 补强：微信“转账金额 50”（无 ¥ 符号）与“¥ 图标渲染”的纯两位小数结果页 + 跳过结果页直接回聊天的兜底状态机
        ParsedPayment composeNoYen = PaymentParser.parsePaymentPreviewContext("com.tencent.mm",
                "转账给 张三 转账金额 50 添加转账说明 转账", 1796995000000L);
        assertNotNull(composeNoYen);
        assertEquals("expense", composeNoYen.type);
        assertEquals(5000L, composeNoYen.amountCents);
        assertEquals("张三", composeNoYen.merchant);

        ParsedPayment resultIconYen = PaymentParser.parseRawText("com.tencent.mm",
                "待 张三 确认收款 88.00 完成", 1796995005000L);
        assertNotNull(resultIconYen);
        assertEquals("expense", resultIconYen.type);
        assertEquals(8800L, resultIconYen.amountCents);
        assertEquals("张三", resultIconYen.merchant);

        PaymentAccessibilityService.FriendTransferTracker tr = new PaymentAccessibilityService.FriendTransferTracker();
        long ft = 1796995100000L;
        assertNull(tr.onWechatScreen("按住 说话 表情 更多功能按钮 聊天中", ft));
        assertNull(tr.onWechatScreen("转账给 张三 转账金额 50 添加转账说明 转账", ft + 2000));
        // FLAG_SECURE 屏蔽密码窗 + 跳过结果页直接回聊天新增“你发起了一笔转账”气泡
        PaymentAccessibilityService.FriendTransferTracker.TransferEvent trEv =
                tr.onWechatScreen("按住 说话 表情 更多功能按钮 ¥50.00 你发起了一笔转账 微信转账", ft + 6000);
        assertNotNull(trEv);
        assertFalse(trEv.cancelled);
        assertEquals(5000L, trEv.amountCents);
        assertEquals("张三", trEv.recipient);

        // 用户在转账输入页直接返回取消 -> 2.5s 渲染宽限期过后才返回 cancelled=true 清空草稿
        assertNull(tr.onWechatScreen("转账给 李四 转账金额 200 添加转账说明 转账", ft + 10000));
        assertNull(tr.onWechatScreen("按住 说话 表情 更多功能按钮 ¥50.00 你发起了一笔转账 微信转账", ft + 12000));
        PaymentAccessibilityService.FriendTransferTracker.TransferEvent cancelEv =
                tr.onWechatScreen("按住 说话 表情 更多功能按钮 ¥50.00 你发起了一笔转账 微信转账", ft + 15000);
        assertNotNull(cancelEv);
        assertTrue(cancelEv.cancelled);

        // 模拟真实小米手机 15:54:27 RemittanceUI -> 15:54:30 UIPageFragmentActivity（全 FLAG_SECURE 空文本）-> 15:54:35 LauncherUI（首帧尚未渲染，200ms 后渲染出新气泡 ¥0.01）
        PaymentAccessibilityService.FriendTransferTracker trReal = new PaymentAccessibilityService.FriendTransferTracker();
        long rt = 1797148463000L;
        assertNull(trReal.onWechatScreen("按住 说话 表情 更多功能按钮 旧消息", "com.tencent.mm.ui.LauncherUI", rt));
        assertNull(trReal.onWechatScreen("", "com.tencent.mm.plugin.remittance.ui.RemittanceUI", rt + 4000));
        assertNull(trReal.onWechatScreen("", "com.tencent.mm.framework.app.UIPageFragmentActivity", rt + 7000));
        // 首帧 LauncherUI 刚恢复时新气泡尚未渲染 -> 必须等待而不清零草稿
        assertNull(trReal.onWechatScreen("按住 说话 表情 更多功能按钮 旧消息", "com.tencent.mm.ui.LauncherUI", rt + 12000));
        // 200ms 后聊天列表渲染出新气泡“¥0.01 你发起了一笔转账 微信转账” -> 立刻直接从气泡提取 ¥0.01 并触发！
        PaymentAccessibilityService.FriendTransferTracker.TransferEvent realEv =
                trReal.onWechatScreen("按住 说话 表情 更多功能按钮 旧消息 ¥0.01 你发起了一笔转账 微信转账",
                        "com.tencent.mm.ui.LauncherUI", rt + 12200);
        assertNotNull(realEv);
        assertFalse(realEv.cancelled);
        assertEquals(1L, realEv.amountCents);

        // 若结果页已抢先落账并调用 resetDraft()，再点“完成”回到聊天绝不重复触发
        assertNull(tr.onWechatScreen("转账给 王五 转账金额 66 添加转账说明 转账", ft + 18000));
        tr.resetDraft();
        assertNull(tr.onWechatScreen("按住 说话 表情 更多功能按钮 ¥50.00 你发起了一笔转账 微信转账 ¥66.00 你发起了一笔转账 微信转账", ft + 20000));
    }

    @Test
    public void taobaoEmbeddedAlipayCashierAndSuccessScreen() {
        long now = 1797161998000L;

        // 1. 淘宝确认订单页（TBBuyActivity）：仅供预览缓存取“合计 ¥21.90”（绝不误取立减前原价 ¥29.90），且绝不直接触发入账
        String tbBuyRaw = "确认订单 冷酸灵牙膏 ¥29.90 店铺立减 -¥8.00 共1件 合计 ¥21.90 提交订单";
        assertNull(PaymentParser.parseRawText("com.taobao.taobao", tbBuyRaw, now));
        ParsedPayment tbBuyPreview = PaymentParser.parsePaymentPreviewContext("com.taobao.taobao", tbBuyRaw, now);
        assertNotNull(tbBuyPreview);
        assertEquals("expense", tbBuyPreview.type);
        assertEquals(2190L, tbBuyPreview.amountCents);
        assertEquals("淘宝", tbBuyPreview.sourceApp);

        // 2. 淘宝内嵌支付宝收银台（MspContainerActivity，包名仍是 com.taobao.taobao）：含“银行卡立减优惠 点击查看”也不被误杀
        String mspRaw = "关闭 支付宝 确认付款 ¥21.90 订单信息 淘宝购物 付款方式 中国银行储蓄卡(0722) 银行卡立减优惠 点击查看 立即付款";
        ParsedPayment mspPreview = PaymentParser.parsePaymentPreviewContext("com.taobao.taobao", mspRaw, now + 4000);
        assertNotNull(mspPreview);
        assertEquals("expense", mspPreview.type);
        assertEquals(2190L, mspPreview.amountCents);
        assertEquals("中国银行", ClassificationRules.inferAccount(mspRaw, "淘宝"));

        // 3. 淘宝支付成功页（UltronTradeHybridActivity）：下方带返现/抽奖/立减及“猜你喜欢 ¥199.00”时仍准确取实付 ¥21.90
        String tbSuccessWithAmt = "支付成功 ¥21.90 查看订单 返回首页 本单奖励返现抽奖 领券立减优惠券 猜你喜欢 电动牙刷 ¥199.00 加入购物车";
        ParsedPayment successParsed = PaymentParser.parseRawText("com.taobao.taobao", tbSuccessWithAmt, now + 8000);
        assertNotNull(successParsed);
        assertEquals("expense", successParsed.type);
        assertEquals(2190L, successParsed.amountCents);
        assertEquals("淘宝", successParsed.sourceApp);

        // 4. 淘宝支付成功页本身未展示金额、仅下方“猜你喜欢”有价格：必须返回 0L 交由缓存补全，绝不能错抓 ¥199.00
        String tbSuccessNoAmt = "支付成功 查看订单 返回首页 猜你喜欢 电动牙刷 ¥199.00 加入购物车";
        ParsedPayment successNoAmtParsed = PaymentParser.parseRawText("com.taobao.taobao", tbSuccessNoAmt, now + 8000);
        assertNotNull(successNoAmtParsed);
        assertEquals(0L, successNoAmtParsed.amountCents);

        // 5. 淘宝历史订单列表（全部订单/待付款/待发货/待收货/释放刷新）与商品详情页必须严格拦截
        String orderListRaw = "全部订单未选中 购物已选中 待付款 待发货 待收货 退款/售后 释放刷新 海澜之家 交易成功 实付款 ¥45";
        assertNull(PaymentParser.parseRawText("com.taobao.taobao", orderListRaw, now));
        assertNull(PaymentParser.parsePaymentPreviewContext("com.taobao.taobao", orderListRaw, now));
        String productDetailRaw = "冷酸灵牙膏 ¥21.90 满减立减 店铺 客服 收藏 加入购物车 立即购买";
        assertNull(PaymentParser.parseRawText("com.taobao.taobao", productDetailRaw, now));
        assertNull(PaymentParser.parsePaymentPreviewContext("com.taobao.taobao", productDetailRaw, now));

        // 6. 淘宝已按中国银行落账后，银行明文快捷支付通知或支付宝通知到达时自动融合，不双记
        Transaction tbTx = makeTx(501L, "expense", 2190L, "淘宝", "中国银行", "", "支付成功 ¥21.90", now);
        tbTx.notificationKey = "access:com.taobao.taobao:expense:2190:" + now + ":1";

        ParsedPayment aliNotify = new ParsedPayment();
        aliNotify.type = "expense";
        aliNotify.amountCents = 2190L;
        aliNotify.sourcePackage = "com.eg.android.AlipayGphone";
        aliNotify.sourceApp = "支付宝";
        aliNotify.rawText = "支付宝 支付成功 ¥21.90";
        aliNotify.occurredAt = now + 2000L;
        aliNotify.notificationKey = "notify:com.eg.android.AlipayGphone:expense:2190:" + (now + 2000L) + ":2";
        Transaction aliTx = makeTx(0L, "expense", 2190L, "支付宝", "中国银行", "", aliNotify.rawText, now + 2000L);
        RecentPaymentGate.FusionMatch tbAliFusion = RecentPaymentGate.evaluateFusionCandidate(
                tbTx, aliTx, aliNotify, new HashSet<>(), false);
        assertNotNull(tbAliFusion);
        assertFalse(tbAliFusion.migrateAccountToIncoming);

        ParsedPayment bankNotify = new ParsedPayment();
        bankNotify.type = "expense";
        bankNotify.amountCents = 2190L;
        bankNotify.sourcePackage = "cmb.pb";
        bankNotify.sourceApp = "招商银行";
        bankNotify.rawText = "招商银行 您账户8928在【支付宝-淘宝】发生快捷支付扣款，人民币21.90";
        bankNotify.occurredAt = now + 3000L;
        bankNotify.notificationKey = "notify:cmb.pb:expense:2190:" + (now + 3000L) + ":3";
        Transaction tbCmbTx = makeTx(502L, "expense", 2190L, "淘宝", "招商银行", "", "支付成功 ¥21.90", now);
        Transaction bankTx = makeTx(0L, "expense", 2190L, "招商银行", "招商银行", "", bankNotify.rawText, now + 3000L);
        RecentPaymentGate.FusionMatch tbBankFusion = RecentPaymentGate.evaluateFusionCandidate(
                tbCmbTx, bankTx, bankNotify, new HashSet<>(), false);
        assertNotNull(tbBankFusion);

        // 7. 支付宝 100060 隐私交易通知（未含金额但含“交易”）可被日志记录以便排查
        assertTrue(PaymentParser.looksPaymentRelated("交易提醒 您有一笔新的交易"));
    }

    @Test
    public void transitCardRouteNotification_parsesSubwayExpenseAndIgnoresInProgress() {
        long now = 1797657048738L;
        ParsedPayment subway = PaymentParser.parseRawText(
                "com.mipay.wallet", "长安通互联互通卡 太白南路 -> 吉祥村：1.80元", now);
        assertNotNull(subway);
        assertEquals("expense", subway.type);
        assertEquals(180L, subway.amountCents);
        assertEquals("长安通互联互通卡", subway.sourceApp);
        assertEquals("太白南路 -> 吉祥村", subway.merchant);
        assertEquals("长安通互联互通卡", ClassificationRules.inferAccount(subway.rawText, subway.sourceApp));
        assertEquals("交通", ClassificationRules.inferCategory(subway.rawText, subway.sourceApp, subway.merchant, subway.type));

        ParsedPayment inProgress = PaymentParser.parseRawText(
                "com.mipay.wallet", "长安通互联互通卡 行程中", now - 200_000L);
        assertNull(inProgress);

        ParsedPayment arrowUnicode = PaymentParser.parseRawText(
                "com.miui.tsmclient", "长安通互联互通卡 科技路 → 小寨：2.70元", now + 1000L);
        assertNotNull(arrowUnicode);
        assertEquals("expense", arrowUnicode.type);
        assertEquals(270L, arrowUnicode.amountCents);
        assertEquals("科技路 → 小寨", arrowUnicode.merchant);
    }

    private static Transaction makeTx(long id, String type, long amountCents, String sourceApp,
                                      String accountName, String merchant, String rawText, long occurredAt) {
        Transaction t = new Transaction();
        t.id = id;
        t.type = type;
        t.amountCents = amountCents;
        t.sourceApp = sourceApp;
        t.accountName = accountName;
        t.merchant = merchant;
        t.rawText = rawText;
        t.occurredAt = occurredAt;
        return t;
    }
}
