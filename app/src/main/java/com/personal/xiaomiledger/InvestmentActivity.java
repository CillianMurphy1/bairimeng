package com.personal.xiaomiledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import android.text.Editable;
import android.text.TextWatcher;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 钱迹风「基金与黄金持仓」管理页：
 * - 顶部总市值与盈亏概览 + 立即刷新行情
 * - 黄金持仓（实时金价、克重、均价、0.4%赎回费净值、一键买入/卖出/编辑）
 * - 基金持仓（4只基准基金 + 支持新增/编辑份额成本/删除）
 * - 自定义基金/黄金行情接口 URL 模板配置 + 每晚 21:00 自动更新开关
 */
public class InvestmentActivity extends Activity {
    private TransactionStore store;
    private LinearLayout root;
    private TextView autoSyncPill;
    private boolean syncing;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applyBackground(this);
        store = new TransactionStore(this);
        buildShell();
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    @Override
    protected void onDestroy() {
        if (store != null) {
            store.close();
        }
        super.onDestroy();
    }

    private void buildShell() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Ui.pageBgColor(this));

        TextView syncBtn = Ui.text(this, "刷新行情", 13, Ui.ACCENT, Typeface.BOLD);
        syncBtn.setBackground(Ui.bg(this, Ui.ACCENT_SOFT, 999));
        syncBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        syncBtn.setOnClickListener(v -> triggerManualSync());
        page.addView(Ui.topBar(this, "基金与黄金", syncBtn));

        ScrollView scroll = new ScrollView(this);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 32));
        Ui.applyBottomNavInset(root, 32);
        scroll.addView(root);
        page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(page);
    }

    private void render() {
        root.removeAllViews();

        List<InvestmentHolding> golds = store.investmentsByType("gold");
        List<InvestmentHolding> funds = store.investmentsByType("fund");
        InvestmentHolding yuebao = store.yuebaoHolding();
        long totalVal = store.totalInvestmentValueCents(null);
        long totalProfit = store.totalInvestmentProfitCents(null);
        long fundVal = store.totalInvestmentValueCents("fund");
        long goldVal = store.totalInvestmentValueCents("gold");

        // 1. 顶部投资总览蓝卡
        root.addView(buildHeroCard(totalVal, totalProfit, fundVal, goldVal));

        // 2. 黄金持仓卡片（频繁买卖）
        root.addView(buildGoldSection(golds));

        // 3. 余额宝货币基金卡片（联动「支付宝余额」，每晚 21:00 按万份收益自动计息）
        root.addView(buildYuebaoSection(yuebao));

        // 4. 基金持仓卡片（短期不动）
        root.addView(buildFundSection(funds));

        // 5. 基金/黄金接口与每晚 21:00 自动更新配置卡
        root.addView(buildApiConfigCard());
    }

    private LinearLayout buildHeroCard(long totalVal, long totalProfit, long fundVal, long goldVal) {
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setBackground(Ui.gradientBg(this, Color.rgb(37, 99, 235), Color.rgb(29, 78, 216), 20));
        hero.setPadding(Ui.dp(this, 20), Ui.dp(this, 18), Ui.dp(this, 20), Ui.dp(this, 18));
        if (Build.VERSION.SDK_INT >= 21) {
            hero.setElevation(Ui.dp(this, 3));
        }
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        heroLp.setMargins(0, 0, 0, Ui.dp(this, 12));
        hero.setLayoutParams(heroLp);

        LinearLayout topRow = Ui.row(this);
        topRow.addView(Ui.text(this, "基金 + 黄金交易池总市值", 13, Color.argb(220, 255, 255, 255), Typeface.NORMAL),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        String schedText = InvestmentQuoteClient.isAutoSyncEnabled(this) ? "每晚 21:00 自动更新" : "自动更新已关闭";
        autoSyncPill = Ui.text(this, schedText, 11, Color.WHITE, Typeface.BOLD);
        autoSyncPill.setBackground(Ui.bg(this, Color.argb(46, 255, 255, 255), 999));
        autoSyncPill.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
        topRow.addView(autoSyncPill);
        hero.addView(topRow);
        hero.addView(Ui.spacer(this, 8));

        boolean fundHidden = PrefsManager.isAccountBalanceHidden(this, TransactionStore.INVESTMENT_FUND_ACCOUNT);
        boolean goldHidden = PrefsManager.isAccountBalanceHidden(this, TransactionStore.INVESTMENT_GOLD_ACCOUNT);
        boolean anyHidden = fundHidden || goldHidden;

        hero.addView(Ui.text(this, anyHidden ? "****" : ("¥ " + PaymentParser.formatMoney(totalVal)),
                32, Color.WHITE, Typeface.BOLD));
        hero.addView(Ui.spacer(this, 6));

        String profitSign = totalProfit >= 0 ? "+" : "-";
        String profitLine = anyHidden
                ? "持仓浮动盈亏 ****"
                : ("持仓浮动盈亏 " + profitSign + "¥" + PaymentParser.formatMoney(Math.abs(totalProfit)));
        TextView profitTv = Ui.text(this, profitLine, 13, Color.argb(235, 255, 255, 255), Typeface.BOLD);
        hero.addView(profitTv);
        hero.addView(Ui.spacer(this, 14));

        LinearLayout split = Ui.row(this);
        split.addView(heroMetric("京东基金", fundHidden ? "****" : ("¥ " + PaymentParser.formatMoney(fundVal))));
        View div = new View(this);
        div.setBackgroundColor(Color.argb(55, 255, 255, 255));
        split.addView(div, new LinearLayout.LayoutParams(Ui.dp(this, 1), Ui.dp(this, 26)));
        split.addView(heroMetric("黄金交易池", goldHidden ? "****" : ("¥ " + PaymentParser.formatMoney(goldVal))));
        hero.addView(split);

        long lastSync = InvestmentQuoteClient.getLastSyncTime(this);
        String summary = InvestmentQuoteClient.getLastSyncSummary(this);
        if (lastSync > 0) {
            hero.addView(Ui.spacer(this, 10));
            String syncLine = "上次同步：" + TransactionStore.formatDateTime(lastSync)
                    + (summary == null || summary.isEmpty() ? "" : " · " + summary);
            hero.addView(Ui.text(this, syncLine, 11, Color.argb(195, 255, 255, 255), Typeface.NORMAL));
        }
        return hero;
    }

    private LinearLayout heroMetric(String label, String value) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        box.addView(Ui.text(this, label, 11, Color.argb(190, 255, 255, 255), Typeface.NORMAL));
        box.addView(Ui.spacer(this, 3));
        box.addView(Ui.text(this, value, 16, Color.WHITE, Typeface.BOLD));
        box.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return box;
    }

    private LinearLayout buildGoldSection(List<InvestmentHolding> golds) {
        LinearLayout card = Ui.card(this);
        LinearLayout header = Ui.row(this);
        header.addView(Ui.text(this, "🪙 黄金交易池（克重 × 实时金价）", 16, Ui.INK, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView addBtn = Ui.text(this, "+ 添加", 13, Ui.ACCENT, Typeface.BOLD);
        addBtn.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        addBtn.setOnClickListener(v -> showEditHoldingDialog(null, "gold"));
        header.addView(addBtn);
        card.addView(header);

        if (golds.isEmpty()) {
            card.addView(Ui.spacer(this, 8));
            card.addView(Ui.text(this, "暂无黄金持仓，点右上角添加", 13, Ui.MUTED, Typeface.NORMAL));
            return card;
        }

        for (final InvestmentHolding g : golds) {
            card.addView(Ui.spacer(this, 10));
            card.addView(Ui.line(this));
            card.addView(Ui.spacer(this, 10));

            LinearLayout titleRow = Ui.row(this);
            titleRow.addView(Ui.text(this, g.name, 15, Ui.INK, Typeface.BOLD),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView priceTag = Ui.chip(this,
                    String.format(Locale.CHINA, "金价 %.2f 元/克", g.lastPrice),
                    Ui.PENDING_AMBER, Ui.PENDING_BG);
            titleRow.addView(priceTag);
            card.addView(titleRow);
            card.addView(Ui.spacer(this, 8));

            boolean goldHidden = PrefsManager.isAccountBalanceHidden(this, TransactionStore.INVESTMENT_GOLD_ACCOUNT);
            long poolVal = g.grossValueCents();
            long profit = g.profitCents();
            double pct = g.profitPct();
            int profitColor = profit >= 0 ? Ui.WARNING : Ui.SUCCESS; // 中国金融习惯：红涨绿跌

            LinearLayout metrics = Ui.row(this);
            metrics.addView(miniStat("交易池克重", goldHidden ? "****" : String.format(Locale.CHINA, "%.4fg", g.quantity), Ui.INK));
            metrics.addView(miniStat("单笔均价", String.format(Locale.CHINA, "%.2f", g.avgCost), Ui.INK));
            metrics.addView(miniStat("交易池市值", goldHidden ? "****" : ("¥" + PaymentParser.formatMoney(poolVal)), Ui.INK));
            metrics.addView(miniStat("浮动盈亏",
                    goldHidden ? "****" : String.format(Locale.CHINA, "%s%.2f\n(%s%.2f%%)",
                            profit >= 0 ? "+" : "-", Math.abs(profit) / 100.0,
                            pct >= 0 ? "+" : "", pct),
                    goldHidden ? Ui.INK : profitColor));
            card.addView(metrics);
            card.addView(Ui.spacer(this, 6));

            List<TransactionStore.GoldLot> openLots = store.openGoldLots(g.id);
            long realizedProfit = store.totalGoldRealizedProfitCents(g.id);
            String realizedStr = goldHidden
                    ? "****"
                    : ((realizedProfit >= 0 ? "+" : "-") + "¥" + PaymentParser.formatMoney(Math.abs(realizedProfit)));
            String feeInfo = String.format(Locale.CHINA,
                    "买金不计支出（浙商→交易池）· 卖金匹配买入单笔核算收益计入收入 · 已落袋 %s · 日期 %s",
                    realizedStr, g.priceDate == null ? "-" : g.priceDate);
            card.addView(Ui.text(this, feeInfo, 11, Ui.MUTED, Typeface.NORMAL));
            card.addView(Ui.spacer(this, 8));

            // 单笔持仓明细入口（查看/微调各笔单价，实时重算单笔均价）
            LinearLayout lotRow = Ui.row(this);
            lotRow.setBackground(Ui.bg(this, Ui.PAPER_LIGHT, 10));
            lotRow.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
            String lotPreview = openLots.isEmpty()
                    ? "单笔持仓明细（暂无）"
                    : String.format(Locale.CHINA, "单笔持仓明细（%d笔 · 最低 %.2f 元/克）",
                    openLots.size(), openLots.get(0).unitPrice);
            lotRow.addView(Ui.text(this, lotPreview, 12, Ui.INK_SUB, Typeface.BOLD),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            lotRow.addView(Ui.text(this, "查看/管理 >", 12, Ui.ACCENT, Typeface.BOLD));
            lotRow.setOnClickListener(v -> showGoldLotsDialog(g));
            card.addView(lotRow);
            card.addView(Ui.spacer(this, 10));

            // 黄金快捷操作行：买入 / 卖出 / 编辑参数
            LinearLayout actions = Ui.row(this);
            TextView buyBtn = pillButton("买入黄金", Ui.WARNING, Ui.EXPENSE_BG);
            buyBtn.setOnClickListener(v -> showGoldTradeDialog(g, true));
            TextView sellBtn = pillButton("卖出黄金", Ui.SUCCESS, Ui.INCOME_BG);
            sellBtn.setOnClickListener(v -> showGoldTradeDialog(g, false));
            TextView editBtn = pillButton("编辑持仓", Ui.ACCENT, Ui.ACCENT_SOFT);
            editBtn.setOnClickListener(v -> showEditHoldingDialog(g, "gold"));

            LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, Ui.dp(this, 36), 1);
            lp1.setMargins(0, 0, Ui.dp(this, 6), 0);
            LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, Ui.dp(this, 36), 1);
            lp2.setMargins(0, 0, Ui.dp(this, 6), 0);
            LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(0, Ui.dp(this, 36), 1);
            actions.addView(buyBtn, lp1);
            actions.addView(sellBtn, lp2);
            actions.addView(editBtn, lp3);
            card.addView(actions);
        }
        return card;
    }

    private LinearLayout buildYuebaoSection(final InvestmentHolding yuebao) {
        LinearLayout card = Ui.card(this);
        LinearLayout header = Ui.row(this);
        header.addView(Ui.text(this, "💰 余额宝货币基金（联动支付宝余额）", 16, Ui.INK, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView cfgBtn = Ui.text(this, yuebao == null ? "+ 配置" : "更换基金", 13, Ui.ACCENT, Typeface.BOLD);
        cfgBtn.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        cfgBtn.setOnClickListener(v -> showEditYuebaoDialog(yuebao));
        header.addView(cfgBtn);
        card.addView(header);

        if (yuebao == null) {
            card.addView(Ui.spacer(this, 8));
            card.addView(Ui.text(this, "尚未绑定余额宝基金代码，点右上角配置（默认南方薪金宝 000687）", 13, Ui.MUTED, Typeface.NORMAL));
            return card;
        }

        long principalCents = store.accountBalanceCents(TransactionStore.ALIPAY_BALANCE_ACCOUNT);
        long estDailyCents = yuebao.estimatedDailyYieldCents(principalCents);
        long cumulativeCents = store.totalYuebaoAutoYieldCents();

        card.addView(Ui.spacer(this, 10));
        card.addView(Ui.line(this));
        card.addView(Ui.spacer(this, 10));

        LinearLayout titleRow = Ui.row(this);
        titleRow.addView(Ui.text(this, yuebao.name, 15, Ui.INK, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView rateTag = Ui.chip(this,
                String.format(Locale.CHINA, "7日年化 %.4f%%", yuebao.dailyChangePct),
                Ui.WARNING, Ui.EXPENSE_BG);
        titleRow.addView(rateTag);
        card.addView(titleRow);
        card.addView(Ui.spacer(this, 8));

        boolean yuebaoHidden = PrefsManager.isAccountBalanceHidden(this, TransactionStore.ALIPAY_BALANCE_ACCOUNT);
        LinearLayout metrics = Ui.row(this);
        metrics.addView(miniStat("余额宝本金", yuebaoHidden ? "****" : ("¥" + PaymentParser.formatMoney(principalCents)), Ui.INK));
        metrics.addView(miniStat("每万份收益",
                yuebao.lastPrice > 0 ? String.format(Locale.CHINA, "%.4f元", yuebao.lastPrice) : "待同步",
                Ui.INK));
        metrics.addView(miniStat("预估日收益", yuebaoHidden ? "****" : ("+¥" + PaymentParser.formatMoney(estDailyCents)), Ui.WARNING));
        metrics.addView(miniStat("已自动结算", yuebaoHidden ? "****" : ("+¥" + PaymentParser.formatMoney(cumulativeCents)), Ui.SUCCESS));
        card.addView(metrics);
        card.addView(Ui.spacer(this, 6));

        String dateLabel = (yuebao.priceDate == null || yuebao.priceDate.isEmpty()) ? "首次同步后对齐" : yuebao.priceDate;
        card.addView(Ui.text(this,
                "基金代码 " + yuebao.code + " · 消费/转入/平账实时联动「支付宝余额」 · 最新收益日 " + dateLabel,
                11, Ui.MUTED, Typeface.NORMAL));
        card.addView(Ui.spacer(this, 8));

        LinearLayout accrualRow = Ui.row(this);
        LinearLayout accrualInfo = new LinearLayout(this);
        accrualInfo.setOrientation(LinearLayout.VERTICAL);
        accrualInfo.addView(Ui.text(this, "每晚 21:00 自动按万份收益计息入账", 13, Ui.INK, Typeface.BOLD));
        accrualInfo.addView(Ui.text(this, "自动向「支付宝余额」记入当日余额宝收益，同日幂等不重复", 11, Ui.MUTED, Typeface.NORMAL));
        accrualRow.addView(accrualInfo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        Switch accrualSwitch = new Switch(this);
        accrualSwitch.setChecked(InvestmentQuoteClient.isYuebaoAutoAccrualEnabled(this));
        accrualSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            InvestmentQuoteClient.setYuebaoAutoAccrualEnabled(this, isChecked);
            Toast.makeText(this, isChecked ? "已开启余额宝自动计息入账" : "已暂停余额宝自动计息（仍会更新年化率）",
                    Toast.LENGTH_SHORT).show();
        });
        accrualRow.addView(accrualSwitch);
        card.addView(accrualRow);
        card.addView(Ui.spacer(this, 10));

        LinearLayout actions = Ui.row(this);
        TextView syncBtn = pillButton("立即刷新收益", Ui.ACCENT, Ui.ACCENT_SOFT);
        syncBtn.setOnClickListener(v -> triggerManualSync());
        TextView adjustBtn = pillButton("平账支付宝余额", Ui.INK_SUB, Ui.PAPER_LIGHT);
        adjustBtn.setOnClickListener(v -> startActivity(
                AdjustBalanceActivity.intentForAccount(this, TransactionStore.ALIPAY_BALANCE_ACCOUNT)));
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, Ui.dp(this, 36), 1);
        lp1.setMargins(0, 0, Ui.dp(this, 6), 0);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, Ui.dp(this, 36), 1);
        actions.addView(syncBtn, lp1);
        actions.addView(adjustBtn, lp2);
        card.addView(actions);
        return card;
    }

    private void showEditYuebaoDialog(final InvestmentHolding existing) {
        final boolean isEdit = existing != null;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20), Ui.dp(this, 4));

        final EditText codeInput = dialogInput("货币基金代码（如 000687）",
                isEdit ? existing.code : TransactionStore.DEFAULT_YUEBAO_CODE, InputType.TYPE_CLASS_TEXT);
        final EditText nameInput = dialogInput("基金名称（如 南方薪金宝货币市场基金）",
                isEdit ? existing.name : TransactionStore.DEFAULT_YUEBAO_NAME, InputType.TYPE_CLASS_TEXT);

        box.addView(Ui.text(this, "余额宝对应货币基金代码", 12, Ui.INK_SUB, Typeface.BOLD));
        box.addView(codeInput);
        box.addView(Ui.spacer(this, 8));
        box.addView(Ui.text(this, "基金名称", 12, Ui.INK_SUB, Typeface.BOLD));
        box.addView(nameInput);
        box.addView(Ui.spacer(this, 8));
        box.addView(Ui.text(this, "本金自动联动「支付宝余额」账户，无需单独填写份额。更换代码后将在下次刷新重新对齐基准日。",
                11, Ui.MUTED, Typeface.NORMAL));

        new AlertDialog.Builder(this)
                .setTitle(isEdit ? "配置余额宝货币基金" : "绑定余额宝货币基金")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    String code = codeInput.getText().toString().trim();
                    String name = nameInput.getText().toString().trim();
                    if (code.isEmpty() || name.isEmpty()) {
                        Toast.makeText(this, "请填写货币基金代码和名称", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    InvestmentHolding h = isEdit ? existing : new InvestmentHolding();
                    h.assetType = "yuebao";
                    h.code = code;
                    h.name = name;
                    h.quantity = Math.max(0L, store.accountBalanceCents(TransactionStore.ALIPAY_BALANCE_ACCOUNT)) / 100.0;
                    h.avgCost = 1.0;
                    h.feeRate = 0.0;
                    if (!isEdit) {
                        h.lastPrice = 0.0;
                        h.dailyChangePct = 0.0;
                        h.priceDate = "";
                    }
                    store.upsertInvestment(h);
                    LedgerWidgetProvider.updateAllWidgets(this);
                    render();
                    Toast.makeText(this, "已保存余额宝基金配置，点「立即刷新收益」同步最新年化", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private LinearLayout buildFundSection(List<InvestmentHolding> funds) {
        LinearLayout card = Ui.card(this);
        LinearLayout header = Ui.row(this);
        header.addView(Ui.text(this, "📈 基金持仓（按净值自动估值）", 16, Ui.INK, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView addBtn = Ui.text(this, "+ 添加基金", 13, Ui.ACCENT, Typeface.BOLD);
        addBtn.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        addBtn.setOnClickListener(v -> showEditHoldingDialog(null, "fund"));
        header.addView(addBtn);
        card.addView(header);

        if (funds.isEmpty()) {
            card.addView(Ui.spacer(this, 8));
            card.addView(Ui.text(this, "暂无基金持仓，点右上角添加基金代码与份额", 13, Ui.MUTED, Typeface.NORMAL));
            return card;
        }

        for (final InvestmentHolding f : funds) {
            card.addView(Ui.spacer(this, 8));
            card.addView(Ui.line(this));

            LinearLayout row = Ui.row(this);
            row.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 4));
            Ui.rippleMasked(row);
            row.setOnClickListener(v -> showEditHoldingDialog(f, "fund"));

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            TextView nameTv = Ui.text(this, f.name, 14, Ui.INK, Typeface.BOLD);
            nameTv.setSingleLine(true);
            left.addView(nameTv);
            left.addView(Ui.spacer(this, 4));

            boolean fundHidden = PrefsManager.isAccountBalanceHidden(this, TransactionStore.INVESTMENT_FUND_ACCOUNT);
            String dailyStr = String.format(Locale.CHINA, "%s%.2f%%",
                    f.dailyChangePct >= 0 ? "+" : "", f.dailyChangePct);
            String sub = fundHidden
                    ? String.format(Locale.CHINA, "%s · 净值 %.4f (%s) · ****份", f.code, f.lastPrice, dailyStr)
                    : String.format(Locale.CHINA, "%s · 净值 %.4f (%s) · %.2f份", f.code, f.lastPrice, dailyStr, f.quantity);
            left.addView(Ui.text(this, sub, 11, Ui.MUTED, Typeface.NORMAL));
            row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            LinearLayout right = new LinearLayout(this);
            right.setOrientation(LinearLayout.VERTICAL);
            right.setGravity(Gravity.END);
            right.addView(Ui.text(this, fundHidden ? "****" : ("¥ " + PaymentParser.formatMoney(f.grossValueCents())),
                    15, Ui.INK, Typeface.BOLD));
            right.addView(Ui.spacer(this, 3));
            long profit = f.profitCents();
            double pct = f.profitPct();
            int pColor = profit >= 0 ? Ui.WARNING : Ui.SUCCESS;
            String pText = fundHidden ? "****" : String.format(Locale.CHINA, "%s%.2f (%s%.2f%%)",
                    profit >= 0 ? "+" : "-", Math.abs(profit) / 100.0,
                    pct >= 0 ? "+" : "", pct);
            right.addView(Ui.text(this, pText, 11, fundHidden ? Ui.MUTED : pColor, Typeface.BOLD));
            row.addView(right);

            card.addView(row);
        }
        return card;
    }

    private LinearLayout buildApiConfigCard() {
        LinearLayout card = Ui.card(this);
        LinearLayout header = Ui.row(this);
        header.addView(Ui.text(this, "🔌 行情接口与定时更新", 16, Ui.INK, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView resetBtn = Ui.text(this, "恢复默认", 12, Ui.MUTED, Typeface.BOLD);
        resetBtn.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        resetBtn.setOnClickListener(v -> {
            InvestmentQuoteClient.resetDefaultApis(this);
            Toast.makeText(this, "已恢复默认基金与黄金接口", Toast.LENGTH_SHORT).show();
            render();
        });
        header.addView(resetBtn);
        card.addView(header);
        card.addView(Ui.spacer(this, 8));

        // 每晚 21:00 自动更新开关
        LinearLayout switchRow = Ui.row(this);
        LinearLayout swInfo = new LinearLayout(this);
        swInfo.setOrientation(LinearLayout.VERTICAL);
        swInfo.addView(Ui.text(this, "每晚 21:00 自动联网更新", 14, Ui.INK, Typeface.BOLD));
        swInfo.addView(Ui.spacer(this, 2));
        swInfo.addView(Ui.text(this, "自动拉取基金净值、余额宝货币基金收益与浙商金价并同步资产余额", 11, Ui.MUTED, Typeface.NORMAL));
        switchRow.addView(swInfo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        Switch autoSwitch = new Switch(this);
        autoSwitch.setChecked(InvestmentQuoteClient.isAutoSyncEnabled(this));
        autoSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            InvestmentQuoteClient.setAutoSyncEnabled(this, isChecked);
            if (isChecked) {
                InvestmentSyncScheduler.scheduleNext21(this);
                Toast.makeText(this, "已开启每晚 21:00 自动更新", Toast.LENGTH_SHORT).show();
            } else {
                InvestmentSyncScheduler.cancel(this);
                Toast.makeText(this, "已关闭自动更新", Toast.LENGTH_SHORT).show();
            }
            if (autoSyncPill != null) {
                autoSyncPill.setText(isChecked ? "每晚 21:00 自动更新" : "自动更新已关闭");
            }
        });
        switchRow.addView(autoSwitch);
        card.addView(switchRow);
        card.addView(Ui.spacer(this, 10));
        card.addView(Ui.line(this));
        card.addView(Ui.spacer(this, 10));

        // 基金接口模板
        card.addView(Ui.text(this, "基金净值接口 URL 模板（{code} 会替换为基金代码）", 12, Ui.INK_SUB, Typeface.BOLD));
        card.addView(Ui.spacer(this, 6));
        final EditText fundApiInput = apiEditText(InvestmentQuoteClient.getFundApiTemplate(this));
        card.addView(fundApiInput);
        card.addView(Ui.spacer(this, 10));

        // 黄金接口模板
        card.addView(Ui.text(this, "黄金行情接口 URL 模板（{code} 会替换为产品SKU）", 12, Ui.INK_SUB, Typeface.BOLD));
        card.addView(Ui.spacer(this, 6));
        final EditText goldApiInput = apiEditText(InvestmentQuoteClient.getGoldApiTemplate(this));
        card.addView(goldApiInput);
        card.addView(Ui.spacer(this, 12));

        Button saveApiBtn = new Button(this);
        saveApiBtn.setText("保存接口配置并立即测试刷新");
        saveApiBtn.setAllCaps(false);
        saveApiBtn.setTextSize(14);
        saveApiBtn.setTextColor(Color.WHITE);
        saveApiBtn.setBackground(Ui.bg(this, Ui.ACCENT, 12));
        saveApiBtn.setOnClickListener(v -> {
            String fUrl = fundApiInput.getText().toString().trim();
            String gUrl = goldApiInput.getText().toString().trim();
            if ((!fUrl.isEmpty() && !fUrl.toLowerCase(Locale.US).startsWith("https://"))
                    || (!gUrl.isEmpty() && !gUrl.toLowerCase(Locale.US).startsWith("https://"))) {
                Toast.makeText(this, "行情接口地址必须使用 https:// 开头", Toast.LENGTH_LONG).show();
                return;
            }
            if (!fUrl.isEmpty()) InvestmentQuoteClient.setFundApiTemplate(this, fUrl);
            if (!gUrl.isEmpty()) InvestmentQuoteClient.setGoldApiTemplate(this, gUrl);
            Toast.makeText(this, "接口已保存，正在刷新行情…", Toast.LENGTH_SHORT).show();
            triggerManualSync();
        });
        card.addView(saveApiBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 44)));
        return card;
    }

    private EditText apiEditText(String value) {
        EditText et = new EditText(this);
        et.setText(value);
        et.setTextSize(12);
        et.setTextColor(Ui.INK);
        et.setBackground(Ui.strokeBg(this, Ui.PAPER_LIGHT, 10, Ui.BORDER));
        et.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        et.setMaxLines(3);
        return et;
    }

    private LinearLayout miniStat(String label, String value, int valueColor) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(Ui.text(this, label, 11, Ui.MUTED, Typeface.NORMAL));
        box.addView(Ui.spacer(this, 3));
        box.addView(Ui.text(this, value, 12, valueColor, Typeface.BOLD));
        box.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return box;
    }

    private TextView pillButton(String label, int textColor, int bgColor) {
        TextView tv = Ui.text(this, label, 13, textColor, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(Ui.bg(this, bgColor, 10));
        return tv;
    }

    private void triggerManualSync() {
        if (syncing) return;
        syncing = true;
        Toast.makeText(this, "正在联网获取基金净值、余额宝收益与金价…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            final InvestmentQuoteClient.SyncResult result = InvestmentQuoteClient.syncAll(getApplicationContext());
            runOnUiThread(() -> {
                syncing = false;
                if (isFinishing() || isDestroyed()) return;
                render();
                Toast.makeText(InvestmentActivity.this, result.message, Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    private void showGoldTradeDialog(final InvestmentHolding gold, final boolean isBuy) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 12), Ui.dp(this, 20), Ui.dp(this, 4));

        final EditText gramsInput = dialogInput("克重（例如 1.0）", "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText priceInput = dialogInput("成交单价 元/克（默认当前金价）",
                String.format(Locale.CHINA, "%.2f", gold.lastPrice > 0 ? gold.lastPrice : gold.avgCost),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);

        box.addView(Ui.text(this, isBuy ? "买入克重（克）" : "卖出/赎回克重（克）", 12, Ui.INK_SUB, Typeface.BOLD));
        box.addView(gramsInput);
        box.addView(Ui.spacer(this, 10));
        box.addView(Ui.text(this, "成交价格（元/克）", 12, Ui.INK_SUB, Typeface.BOLD));
        box.addView(priceInput);

        final EditText actualBankInput;
        final Spinner lotSpinner;
        final List<TransactionStore.GoldLot> openLotsForSell;
        final TextView sellPreviewTv;
        if (!isBuy) {
            box.addView(Ui.spacer(this, 10));
            box.addView(Ui.text(this, "实际回款到「浙商银行」金额（元，可选）", 12, Ui.INK_SUB, Typeface.BOLD));
            actualBankInput = dialogInput(
                    "留空则直接按 克重 × 单价 统计（不重复扣手续费）",
                    "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            box.addView(actualBankInput);

            openLotsForSell = store.openGoldLots(gold.id);
            box.addView(Ui.spacer(this, 10));
            box.addView(Ui.text(this, "匹配买入订单（用于核算本次卖金利润）", 12, Ui.INK_SUB, Typeface.BOLD));
            List<String> lotLabels = new ArrayList<>();
            lotLabels.add("自动匹配最低价单笔（推荐）");
            SimpleDateFormat lotDf = new SimpleDateFormat("MM-dd", Locale.CHINA);
            for (TransactionStore.GoldLot lot : openLotsForSell) {
                String dStr = lot.boughtAt > 0 ? (" · " + lotDf.format(new Date(lot.boughtAt))) : "";
                lotLabels.add(String.format(Locale.CHINA, "%s · %.2f 元/克%s",
                        TransactionStore.formatGrams(lot.grams), lot.unitPrice, dStr));
            }
            lotSpinner = new Spinner(this);
            ArrayAdapter<String> lotAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, lotLabels);
            lotAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            lotSpinner.setAdapter(lotAdapter);
            lotSpinner.setBackground(Ui.strokeBg(this, Ui.PAPER_LIGHT, 10, Ui.BORDER));
            box.addView(lotSpinner);

            box.addView(Ui.spacer(this, 8));
            sellPreviewTv = Ui.text(this, "输入卖出克重后，自动核算匹配成本与预计平仓收益…", 12, Ui.MUTED, Typeface.NORMAL);
            sellPreviewTv.setBackground(Ui.bg(this, Ui.CHIP_BG, 10));
            sellPreviewTv.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
            box.addView(sellPreviewTv);

            Runnable updateSellPreview = () -> {
                double gVal = parseDouble(gramsInput.getText().toString(), 0);
                double pVal = parseDouble(priceInput.getText().toString(), gold.lastPrice);
                double abVal = parseDouble(actualBankInput.getText().toString(), -1.0);
                if (gVal <= 0 || pVal <= 0) {
                    sellPreviewTv.setText("输入卖出克重后，自动核算匹配成本与预计平仓收益…");
                    sellPreviewTv.setTextColor(Ui.MUTED);
                    return;
                }
                long bankCents = Math.round((abVal > 0 ? abVal : gVal * pVal) * 100.0);
                int selIdx = lotSpinner.getSelectedItemPosition();
                long prefId = (selIdx > 0 && selIdx - 1 < openLotsForSell.size())
                        ? openLotsForSell.get(selIdx - 1).id : 0L;
                TransactionStore.GoldSellPreview pv = store.previewGoldSell(gold.id, gVal, bankCents, prefId);
                if (!pv.ok) {
                    sellPreviewTv.setText("⚠️ " + pv.errorMessage);
                    sellPreviewTv.setTextColor(Ui.WARNING);
                } else {
                    String sign = pv.realizedProfitCents >= 0 ? "+" : "-";
                    sellPreviewTv.setText("✓ 匹配：" + pv.matchedLotDesc
                            + "\n买入成本 ¥" + PaymentParser.formatMoney(pv.matchedCostCents)
                            + " · 平仓利润 " + sign + "¥" + PaymentParser.formatMoney(Math.abs(pv.realizedProfitCents))
                            + "（将计入收入）");
                    sellPreviewTv.setTextColor(pv.realizedProfitCents >= 0 ? Ui.SUCCESS : Ui.WARNING);
                }
            };
            TextWatcher previewWatcher = new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(Editable s) { updateSellPreview.run(); }
            };
            gramsInput.addTextChangedListener(previewWatcher);
            priceInput.addTextChangedListener(previewWatcher);
            actualBankInput.addTextChangedListener(previewWatcher);
            lotSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) { updateSellPreview.run(); }
                @Override public void onNothingSelected(AdapterView<?> parent) {}
            });
        } else {
            actualBankInput = null;
            lotSpinner = null;
            openLotsForSell = null;
            sellPreviewTv = null;
        }

        box.addView(Ui.spacer(this, 10));
        final CheckBox syncBankCheck = new CheckBox(this);
        syncBankCheck.setChecked(true);
        syncBankCheck.setTextSize(13);
        syncBankCheck.setTextColor(Ui.INK);
        syncBankCheck.setText(isBuy
                ? "同步从「浙商银行」转入黄金交易池（不计支出）"
                : "同步回款到「浙商银行」（平仓利润自动计入收入）");
        box.addView(syncBankCheck);

        new AlertDialog.Builder(this)
                .setTitle((isBuy ? "买入 " : "卖出/赎回 ") + gold.name)
                .setView(box)
                .setPositiveButton("确定", (d, w) -> {
                    double grams = parseDouble(gramsInput.getText().toString(), 0);
                    double price = parseDouble(priceInput.getText().toString(), gold.lastPrice);
                    double actualBank = actualBankInput == null ? -1.0
                            : parseDouble(actualBankInput.getText().toString(), -1.0);
                    if (grams <= 0 || price <= 0) {
                        Toast.makeText(this, "请输入有效的克重和单价", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    long preferredLotId = 0L;
                    if (!isBuy && lotSpinner != null && openLotsForSell != null) {
                        int selIdx = lotSpinner.getSelectedItemPosition();
                        if (selIdx > 0 && selIdx - 1 < openLotsForSell.size()) {
                            preferredLotId = openLotsForSell.get(selIdx - 1).id;
                        }
                    }
                    boolean syncBank = syncBankCheck.isChecked();
                    if (syncBank) {
                        double bankYuan = (!isBuy && actualBank > 0) ? actualBank : (grams * price);
                        long bankCents = Math.round(bankYuan * 100.0);
                        String note = (isBuy ? "手动买入 " : "手动卖出 ") + gold.name + " " + TransactionStore.formatGrams(grams);
                        TransactionStore.GoldTradeResult res = store.applyGoldTradeTransaction(
                                gold.id, "浙商银行", isBuy, bankCents, grams, "手动买卖金", note,
                                "", System.currentTimeMillis(), "", false, preferredLotId);
                        if (!res.success) {
                            Toast.makeText(this, res.errorMessage, Toast.LENGTH_LONG).show();
                            return;
                        }
                        LedgerWidgetProvider.updateAllWidgets(this);
                        String toastMsg;
                        if (res.duplicate) {
                            toastMsg = "已合并同笔黄金交易，未重复扣款";
                        } else if (isBuy) {
                            toastMsg = "已从浙商银行转入黄金交易池（不计支出）并重算均价";
                        } else {
                            String sign = res.realizedProfitCents >= 0 ? "+" : "-";
                            toastMsg = "已平仓回款至浙商银行，利润 " + sign + "¥"
                                    + PaymentParser.formatMoney(Math.abs(res.realizedProfitCents)) + " 已计入收入";
                        }
                        Toast.makeText(this, toastMsg, Toast.LENGTH_LONG).show();
                        render();
                        return;
                    }
                    boolean ok = store.recordGoldTrade(gold.id, isBuy, grams, price, false, actualBank, preferredLotId);
                    if (!ok) {
                        Toast.makeText(this, "当前黄金持仓不足，卖出已取消", Toast.LENGTH_LONG).show();
                        return;
                    }
                    LedgerWidgetProvider.updateAllWidgets(this);
                    String msg = isBuy ? "已记录买入并重算交易池均价" : "已记录卖出并核算平仓利润计入收入";
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                    render();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showEditHoldingDialog(final InvestmentHolding existing, final String defaultType) {
        final boolean isEdit = existing != null;
        final String assetType = isEdit ? existing.assetType : defaultType;
        final boolean isGold = "gold".equals(assetType);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20), Ui.dp(this, 4));

        final EditText codeInput = dialogInput(isGold ? "产品 SKU（如 1961543816）" : "基金代码（如 008702）",
                isEdit ? existing.code : (isGold ? "1961543816" : ""), InputType.TYPE_CLASS_TEXT);
        final EditText nameInput = dialogInput(isGold ? "名称（如 浙商黄金）" : "基金名称",
                isEdit ? existing.name : "", InputType.TYPE_CLASS_TEXT);
        final EditText qtyInput = dialogInput(isGold ? "持仓克重（克）" : "持有份额（份）",
                isEdit ? String.format(Locale.CHINA, "%.4f", existing.quantity) : "",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText costInput = dialogInput(isGold ? "持仓均价（元/克）" : "持仓成本单价（元/份）",
                isEdit ? String.format(Locale.CHINA, "%.4f", existing.avgCost) : "",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText feeInput = dialogInput("赎回手续费率 %（如 0.40）",
                isEdit ? String.format(Locale.CHINA, "%.2f", existing.feeRate * 100.0) : (isGold ? "0.40" : "0.00"),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);

        box.addView(Ui.text(this, isGold ? "产品 SKU" : "基金代码", 12, Ui.INK_SUB, Typeface.BOLD));
        box.addView(codeInput);
        box.addView(Ui.spacer(this, 8));
        box.addView(Ui.text(this, "名称", 12, Ui.INK_SUB, Typeface.BOLD));
        box.addView(nameInput);
        box.addView(Ui.spacer(this, 8));
        box.addView(Ui.text(this, isGold ? "持仓克重（克）" : "持有份额（份）", 12, Ui.INK_SUB, Typeface.BOLD));
        box.addView(qtyInput);
        box.addView(Ui.spacer(this, 8));
        box.addView(Ui.text(this, isGold ? "持仓均价（元/克）" : "单位成本（元/份）", 12, Ui.INK_SUB, Typeface.BOLD));
        box.addView(costInput);
        box.addView(Ui.spacer(this, 8));
        box.addView(Ui.text(this, "赎回费率（%）", 12, Ui.INK_SUB, Typeface.BOLD));
        box.addView(feeInput);

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(isEdit ? "编辑持仓" : (isGold ? "添加黄金持仓" : "添加基金持仓"))
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    String code = codeInput.getText().toString().trim();
                    String name = nameInput.getText().toString().trim();
                    double qty = parseDouble(qtyInput.getText().toString(), -1);
                    double cost = parseDouble(costInput.getText().toString(), -1);
                    double feePct = parseDouble(feeInput.getText().toString(), 0);
                    if (code.isEmpty() || name.isEmpty() || qty < 0 || cost < 0 || feePct < 0 || feePct > 100) {
                        Toast.makeText(this, "请完整填写代码、名称、数量、成本，且赎回费率需在 0~100% 之间", Toast.LENGTH_LONG).show();
                        return;
                    }
                    Runnable commitSave = () -> {
                        InvestmentHolding h = isEdit ? existing : new InvestmentHolding();
                        h.assetType = assetType;
                        h.code = code;
                        h.name = name;
                        h.quantity = qty;
                        h.avgCost = cost;
                        h.feeRate = Math.max(0.0, Math.min(1.0, feePct / 100.0));
                        if (!isEdit) {
                            h.lastPrice = cost;
                            h.priceDate = "";
                        }
                        store.upsertInvestment(h);
                        LedgerWidgetProvider.updateAllWidgets(this);
                        render();
                    };
                    boolean goldBasisChanged = isEdit && isGold
                            && (Math.abs(existing.quantity - qty) > 0.0001 || Math.abs(existing.avgCost - cost) > 0.0001);
                    if (goldBasisChanged) {
                        new AlertDialog.Builder(this)
                                .setTitle("确认重置黄金持仓基线")
                                .setMessage("修改持仓克重或均价会清空现有单笔持仓明细并重置核销基线（建议优先通过「单笔持仓明细」逐笔修改）。确定继续覆盖吗？")
                                .setPositiveButton("确认覆盖", (cd, cw) -> commitSave.run())
                                .setNegativeButton("取消", null)
                                .show();
                    } else {
                        commitSave.run();
                    }
                })
                .setNegativeButton("取消", null);

        if (isEdit) {
            builder.setNeutralButton("删除", (d, w) -> {
                new AlertDialog.Builder(this)
                        .setTitle("确认删除持仓")
                        .setMessage("删除「" + existing.name + "」将同步清除其关联持仓明细"
                                + (isGold ? "及黄金平仓记录" : "") + "，确认删除？")
                        .setPositiveButton("删除", (cd, cw) -> {
                            store.deleteInvestment(existing.id);
                            LedgerWidgetProvider.updateAllWidgets(this);
                            Toast.makeText(this, "已删除持仓", Toast.LENGTH_SHORT).show();
                            render();
                        })
                        .setNegativeButton("取消", null)
                        .show();
            });
        }
        builder.show();
    }

    private void showGoldLotsDialog(final InvestmentHolding gold) {
        final long snapshotMaxTradeId = store.latestGoldTradeId(gold.id);
        final List<TransactionStore.GoldLot> lots = new ArrayList<>(store.openGoldLots(gold.id));
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 18), Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 8));
        sv.addView(box);

        double totalG = 0.0;
        double totalCost = 0.0;
        for (TransactionStore.GoldLot l : lots) {
            totalG += l.grams;
            totalCost += l.grams * l.unitPrice;
        }
        double avg = totalG > 0.000001 ? (totalCost / totalG) : 0.0;
        box.addView(Ui.text(this,
                String.format(Locale.CHINA, "共 %d 笔 · %.4fg · 单笔均价 %.2f 元/克", lots.size(), totalG, avg),
                13, Ui.INK, Typeface.BOLD));
        box.addView(Ui.spacer(this, 4));
        box.addView(Ui.text(this, "卖出黄金时自动按单价从低到高逐笔核销，点击任意一笔可编辑或删除", 11, Ui.MUTED, Typeface.NORMAL));
        box.addView(Ui.spacer(this, 10));

        final AlertDialog[] holder = new AlertDialog[1];
        SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
        if (lots.isEmpty()) {
            box.addView(Ui.text(this, "当前暂无在持单笔，可点击下方「新增单笔」添加", 12, Ui.MUTED, Typeface.NORMAL));
        } else {
            for (int i = 0; i < lots.size(); i++) {
                final int idx = i;
                final TransactionStore.GoldLot lot = lots.get(i);
                LinearLayout row = Ui.row(this);
                row.setBackground(Ui.bg(this, Ui.PAPER_LIGHT, 10));
                row.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.setMargins(0, 0, 0, Ui.dp(this, 6));
                row.setLayoutParams(rlp);

                LinearLayout left = new LinearLayout(this);
                left.setOrientation(LinearLayout.VERTICAL);
                String tag = idx == 0 ? "  [下次优先核销]" : "";
                left.addView(Ui.text(this,
                        String.format(Locale.CHINA, "%s · %.2f 元/克%s",
                                TransactionStore.formatGrams(lot.grams), lot.unitPrice, tag),
                        13, Ui.INK, Typeface.BOLD));
                String dateStr = lot.boughtAt > 0 ? df.format(new Date(lot.boughtAt)) : "历史基线";
                String noteStr = (lot.note == null || lot.note.trim().isEmpty()) ? "" : (" · " + lot.note.trim());
                left.addView(Ui.text(this, dateStr + noteStr, 11, Ui.MUTED, Typeface.NORMAL));
                row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

                double diff = (gold.lastPrice - lot.unitPrice) * lot.grams;
                int pColor = diff >= 0 ? Ui.WARNING : Ui.SUCCESS;
                row.addView(Ui.text(this,
                        String.format(Locale.CHINA, "%s%.2f", diff >= 0 ? "+" : "-", Math.abs(diff)),
                        12, pColor, Typeface.BOLD));

                row.setOnClickListener(v -> {
                    if (holder[0] != null) holder[0].dismiss();
                    showEditSingleLotDialog(gold, lots, idx, snapshotMaxTradeId);
                });
                box.addView(row);
            }
        }

        holder[0] = new AlertDialog.Builder(this)
                .setTitle(gold.name + " · 单笔持仓明细")
                .setView(sv)
                .setPositiveButton("新增单笔", (d, w) -> showEditSingleLotDialog(gold, lots, -1, snapshotMaxTradeId))
                .setNegativeButton("关闭", null)
                .show();
    }

    private void showEditSingleLotDialog(final InvestmentHolding gold,
                                         final List<TransactionStore.GoldLot> lots,
                                         final int editIndex,
                                         final long snapshotMaxTradeId) {
        final boolean isEdit = editIndex >= 0 && editIndex < lots.size();
        final TransactionStore.GoldLot existing = isEdit ? lots.get(editIndex) : null;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 12), Ui.dp(this, 20), Ui.dp(this, 4));

        final EditText gramsInput = dialogInput("克重（例如 1）",
                isEdit ? String.format(Locale.CHINA, "%.4f", existing.grams) : "1",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText priceInput = dialogInput("买入单价（元/克）",
                isEdit ? String.format(Locale.CHINA, "%.2f", existing.unitPrice)
                        : String.format(Locale.CHINA, "%.2f", gold.lastPrice > 0 ? gold.lastPrice : gold.avgCost),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText noteInput = dialogInput("备注（可选）",
                isEdit && existing.note != null ? existing.note : "",
                InputType.TYPE_CLASS_TEXT);

        box.addView(Ui.text(this, "克重（克）", 12, Ui.INK_SUB, Typeface.BOLD));
        box.addView(gramsInput);
        box.addView(Ui.spacer(this, 8));
        box.addView(Ui.text(this, "买入单价（元/克）", 12, Ui.INK_SUB, Typeface.BOLD));
        box.addView(priceInput);
        box.addView(Ui.spacer(this, 8));
        box.addView(Ui.text(this, "备注", 12, Ui.INK_SUB, Typeface.BOLD));
        box.addView(noteInput);

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(isEdit ? "编辑单笔持仓" : "新增单笔持仓")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    double g = parseDouble(gramsInput.getText().toString(), 0);
                    double p = parseDouble(priceInput.getText().toString(), -1);
                    if (g <= 0 || p < 0) {
                        Toast.makeText(this, "请输入有效的克重和单价", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String note = noteInput.getText().toString().trim();
                    if (isEdit) {
                        existing.grams = g;
                        existing.unitPrice = p;
                        existing.note = note;
                    } else {
                        lots.add(new TransactionStore.GoldLot(g, p, System.currentTimeMillis(), note));
                    }
                    if (!store.saveGoldLots(gold.id, lots, snapshotMaxTradeId)) {
                        Toast.makeText(this, "编辑期间有新的自动买卖金记录入账，已刷新，请重新打开明细再编辑", Toast.LENGTH_LONG).show();
                        render();
                        return;
                    }
                    LedgerWidgetProvider.updateAllWidgets(this);
                    render();
                    Toast.makeText(this, "已更新单笔持仓并重算均价", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null);
        if (isEdit) {
            builder.setNeutralButton("删除该笔", (d, w) -> {
                lots.remove(editIndex);
                if (!store.saveGoldLots(gold.id, lots, snapshotMaxTradeId)) {
                    Toast.makeText(this, "编辑期间有新的自动买卖金记录入账，已刷新，请重新打开明细再编辑", Toast.LENGTH_LONG).show();
                    render();
                    return;
                }
                LedgerWidgetProvider.updateAllWidgets(this);
                render();
                Toast.makeText(this, "已删除该笔持仓并重算均价", Toast.LENGTH_SHORT).show();
            });
        }
        builder.show();
    }

    private EditText dialogInput(String hint, String value, int inputType) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(value);
        et.setSingleLine(true);
        et.setInputType(inputType);
        et.setTextSize(14);
        return et;
    }

    private static double parseDouble(String raw, double fallback) {
        if (raw == null) return fallback;
        try {
            return Double.parseDouble(raw.trim());
        } catch (Exception e) {
            return fallback;
        }
    }
}
