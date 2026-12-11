package com.personal.xiaomiledger;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 钱迹清新现代风首页：
 * - Tab 0「明细」：本月收支蓝卡 + 预算日均条 + 智能待确认横幅 + 按日期分组流水
 * - Tab 1「资产」：净资产蓝卡 + 资金账户明细 + 自动记账入口
 */
public class MainActivity extends Activity {
    private static final int TAB_BILLS = 0;
    private static final int TAB_ASSETS = 1;
    private static final String FILTER_ALL = "all";
    private static final String FILTER_EXPENSE = "expense";
    private static final String FILTER_INCOME = "income";
    private static final String FILTER_TRANSFER = "transfer";
    private static final String FILTER_REFUND = "refund";
    private static final String STATE_YEAR = "state_year";
    private static final String STATE_MONTH = "state_month";
    private static final String STATE_TAB = "state_tab";
    private static final String STATE_FILTER = "state_filter";

    private TransactionStore store;
    private Calendar selectedMonth = Calendar.getInstance();
    private int currentTab = TAB_BILLS;
    private String billFilter = FILTER_ALL;

    private FrameLayout screenView;
    private TextView monthText;
    private LinearLayout contentContainer;
    private ScrollView mainScroll;
    private LinearLayout bottomNavBar;

    private float drawerSwipeStartX;
    private float drawerSwipeStartY;
    private boolean drawerSwipeWatching;
    private boolean drawerSwipeOpened;
    private Dialog drawerDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        selectedMonth.set(Calendar.DAY_OF_MONTH, 1);
        if (savedInstanceState != null) {
            selectedMonth.set(Calendar.YEAR, savedInstanceState.getInt(STATE_YEAR, selectedMonth.get(Calendar.YEAR)));
            selectedMonth.set(Calendar.MONTH, savedInstanceState.getInt(STATE_MONTH, selectedMonth.get(Calendar.MONTH)));
            currentTab = savedInstanceState.getInt(STATE_TAB, TAB_BILLS);
            billFilter = savedInstanceState.getString(STATE_FILTER, FILTER_ALL);
        }
        Ui.applyBackground(this);
        if (Build.VERSION.SDK_INT >= 29) {
            getWindow().getAttributes().layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
        }
        store = new TransactionStore(this);
        store.syncInvestmentAccountBalances();
        buildUi();
        requestPostNotifications();
        InvestmentSyncScheduler.scheduleNext21(this);
        LedgerKeepAliveService.ensureRunning(this);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_YEAR, selectedMonth.get(Calendar.YEAR));
        outState.putInt(STATE_MONTH, selectedMonth.get(Calendar.MONTH));
        outState.putInt(STATE_TAB, currentTab);
        outState.putString(STATE_FILTER, billFilter);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Ui.applyBackground(this);
        if (screenView != null) {
            screenView.setBackgroundColor(Ui.pageBgColor(this));
        }
        LedgerKeepAliveService.ensureRunning(this);
        refresh();
        LedgerWidgetProvider.updateAllWidgets(this);
    }

    @Override
    protected void onDestroy() {
        if (drawerDialog != null && drawerDialog.isShowing()) {
            drawerDialog.dismiss();
        }
        if (store != null) {
            store.close();
        }
        super.onDestroy();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        handleDrawerSwipe(event);
        return super.dispatchTouchEvent(event);
    }

    private void handleDrawerSwipe(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                drawerSwipeStartX = event.getX();
                drawerSwipeStartY = event.getY();
                drawerSwipeWatching = drawerSwipeStartX <= Ui.dp(this, 28);
                drawerSwipeOpened = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (!drawerSwipeWatching || drawerSwipeOpened) return;
                float dx = event.getX() - drawerSwipeStartX;
                float dy = Math.abs(event.getY() - drawerSwipeStartY);
                if (dx > Ui.dp(this, 68) && dx > dy * 1.4f) {
                    drawerSwipeOpened = true;
                    drawerSwipeWatching = false;
                    showDrawer();
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                drawerSwipeWatching = false;
                drawerSwipeOpened = false;
                break;
        }
    }

    private void buildUi() {
        screenView = new FrameLayout(this);
        screenView.setBackgroundColor(Ui.pageBgColor(this));
        FrameLayout screen = screenView;

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        page.addView(topBar());

        mainScroll = new ScrollView(this);
        mainScroll.setClipToPadding(false);
        mainScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        contentContainer = new LinearLayout(this);
        contentContainer.setOrientation(LinearLayout.VERTICAL);
        contentContainer.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 96));
        mainScroll.addView(contentContainer);
        page.addView(mainScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        page.addView(Ui.line(this));
        bottomNavBar = Ui.row(this);
        bottomNavBar.setBackgroundColor(Ui.PANEL);
        bottomNavBar.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 8));
        bottomNavBar.setMinimumHeight(Ui.dp(this, 56));
        Ui.applyBottomNavInset(bottomNavBar, 8);
        page.addView(bottomNavBar);

        screen.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 居中悬浮记一笔按钮（钱迹清新蓝）
        TextView fab = Ui.text(this, "+", 30, Color.WHITE, Typeface.NORMAL);
        fab.setGravity(Gravity.CENTER);
        fab.setBackground(Ui.gradientBg(this, Ui.ACCENT_LIGHT, Ui.ACCENT, 999));
        if (Build.VERSION.SDK_INT >= 21) {
            fab.setElevation(Ui.dp(this, Ui.ELEVATION_FAB));
        }
        fab.setOnClickListener(v -> startActivity(new Intent(this, AddBillActivity.class)));
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(
                Ui.dp(this, 56), Ui.dp(this, 56), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        fabLp.setMargins(0, 0, 0, Ui.dp(this, 18));
        screen.addView(fab, fabLp);
        Ui.applyBottomMarginInset(fab, 18);

        setContentView(screen);
    }

    // ── 顶部栏 ──

    private LinearLayout topBar() {
        LinearLayout bar = Ui.row(this);
        bar.setBackgroundColor(Ui.PANEL);
        int top = Ui.statusBarHeight(this);
        bar.setPadding(Ui.dp(this, 10), top + Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 8));
        if (Build.VERSION.SDK_INT >= 21) {
            bar.setElevation(Ui.dp(this, 1));
        }

        TextView menu = Ui.text(this, "☰", 22, Ui.INK, Typeface.NORMAL);
        menu.setGravity(Gravity.CENTER);
        menu.setOnClickListener(v -> showDrawer());
        bar.addView(menu, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 40)));

        LinearLayout monthWrap = Ui.row(this);
        monthWrap.setGravity(Gravity.CENTER);
        monthWrap.setBackground(Ui.bg(this, Ui.CHIP_BG, 999));
        monthWrap.setPadding(Ui.dp(this, 14), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        monthText = Ui.text(this, monthTitle() + " ▾", 15, Ui.INK, Typeface.BOLD);
        monthWrap.addView(monthText);
        monthWrap.setOnClickListener(v -> showMonthPicker());

        LinearLayout centerBox = new LinearLayout(this);
        centerBox.setGravity(Gravity.CENTER);
        centerBox.addView(monthWrap);
        bar.addView(centerBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView calBtn = Ui.text(this, "日历", 13, Ui.INK_SUB, Typeface.BOLD);
        calBtn.setGravity(Gravity.CENTER);
        calBtn.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        calBtn.setOnClickListener(v -> startActivity(new Intent(this, CalendarActivity.class)));
        bar.addView(calBtn);

        TextView searchBtn = Ui.text(this, "搜索", 13, Ui.INK_SUB, Typeface.BOLD);
        searchBtn.setGravity(Gravity.CENTER);
        searchBtn.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
        searchBtn.setOnClickListener(v -> startActivity(new Intent(this, SearchActivity.class)));
        bar.addView(searchBtn);

        return bar;
    }

    private void renderBottomNav() {
        bottomNavBar.removeAllViews();
        bottomNavBar.addView(navItem("明细", currentTab == TAB_BILLS, v -> switchTab(TAB_BILLS)));
        bottomNavBar.addView(navItem("资产", currentTab == TAB_ASSETS, v -> switchTab(TAB_ASSETS)));

        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1));
        bottomNavBar.addView(spacer);

        bottomNavBar.addView(navItem("统计", false, v -> startActivity(new Intent(this, StatsActivity.class))));
        bottomNavBar.addView(navItem("预算", false, v -> startActivity(new Intent(this, BudgetActivity.class))));
    }

    private LinearLayout navItem(String label, boolean active, View.OnClickListener listener) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 2));
        item.setOnClickListener(listener);

        View dot = new View(this);
        dot.setBackground(Ui.bg(this, active ? Ui.ACCENT : Color.TRANSPARENT, 999));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(Ui.dp(this, 16), Ui.dp(this, 3));
        dotLp.setMargins(0, 0, 0, Ui.dp(this, 4));
        item.addView(dot, dotLp);

        TextView tv = Ui.text(this, label, 13, active ? Ui.ACCENT : Ui.MUTED,
                active ? Typeface.BOLD : Typeface.NORMAL);
        item.addView(tv);

        item.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return item;
    }

    private void switchTab(int tab) {
        if (currentTab == tab) return;
        currentTab = tab;
        refresh();
        if (mainScroll != null) {
            mainScroll.scrollTo(0, 0);
        }
    }

    // ── 刷新内容 ──

    private void refresh() {
        if (monthText != null) {
            monthText.setText(monthTitle() + " ▾");
        }
        renderBottomNav();
        contentContainer.removeAllViews();
        if (currentTab == TAB_BILLS) {
            addMonthlyHeroCard();
            addPendingConfirmBanner();
            addQuickActionStrip();
            addBillFilterBar();
            addDailyGroupedBills();
        } else {
            addAssetHeroCard();
            addAccountsCard();
            addAutoBookkeepingCard();
        }
    }

    // ── Tab 0: 明细（钱迹风） ──

    private void addMonthlyHeroCard() {
        long[] range = selectedMonthRange();
        long income = store.sumBetween("income", range[0], range[1]);
        long expense = store.netExpenseBetween(range[0], range[1]);
        long refundTotal = store.refundSumBetween(range[0], range[1]);
        long balance = income - expense;

        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setBackground(Ui.gradientBg(this, Ui.ACCENT, Ui.ACCENT_DARK, 20));
        hero.setPadding(Ui.dp(this, 20), Ui.dp(this, 18), Ui.dp(this, 20), Ui.dp(this, 18));
        if (Build.VERSION.SDK_INT >= 21) {
            hero.setElevation(Ui.dp(this, 3));
        }
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        heroLp.setMargins(0, 0, 0, Ui.dp(this, 12));
        hero.setLayoutParams(heroLp);

        LinearLayout topRow = Ui.row(this);
        String expenseHeading = monthTitle() + " · 净支出"
                + (refundTotal > 0 ? ("（已冲减退款 ¥" + PaymentParser.formatMoney(refundTotal) + "）") : "");
        topRow.addView(Ui.text(this, expenseHeading, 12, Color.argb(220, 255, 255, 255), Typeface.NORMAL),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView statsPill = Ui.text(this, "图表统计 ›", 12, Color.WHITE, Typeface.BOLD);
        statsPill.setBackground(Ui.bg(this, Color.argb(46, 255, 255, 255), 999));
        statsPill.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
        statsPill.setOnClickListener(v -> startActivity(new Intent(this, StatsActivity.class)));
        topRow.addView(statsPill);
        hero.addView(topRow);
        hero.addView(Ui.spacer(this, 8));

        TextView expenseHeroVal = Ui.text(this, formatYuanSigned(expense), 34, Color.WHITE, Typeface.BOLD);
        expenseHeroVal.setOnClickListener(v -> setBillFilter(FILTER_EXPENSE));
        hero.addView(expenseHeroVal);
        hero.addView(Ui.spacer(this, 14));

        LinearLayout subRow = Ui.row(this);
        LinearLayout incomeMetric = heroMetric("本月收入", formatYuanSigned(income));
        incomeMetric.setOnClickListener(v -> setBillFilter(FILTER_INCOME));
        subRow.addView(incomeMetric);
        View divider = new View(this);
        divider.setBackgroundColor(Color.argb(55, 255, 255, 255));
        subRow.addView(divider, new LinearLayout.LayoutParams(Ui.dp(this, 1), Ui.dp(this, 26)));
        LinearLayout balanceMetric = heroMetric("本月结余", formatYuanSigned(balance));
        balanceMetric.setOnClickListener(v -> setBillFilter(FILTER_ALL));
        subRow.addView(balanceMetric);
        hero.addView(subRow);

        // 本月预算进度条（若设置了总预算）
        TransactionStore.BudgetProgress bp = store.currentMonthBudgetProgress("总预算", System.currentTimeMillis());
        if (bp != null && bp.budgetCents > 0 && isCurrentMonth()) {
            hero.addView(Ui.spacer(this, 14));
            LinearLayout budgetRow = Ui.row(this);
            String leftText = bp.overBudget
                    ? "本月预算已超支 " + PaymentParser.formatMoney(bp.spentCents - bp.budgetCents)
                    : "预算剩余 " + PaymentParser.formatMoney(bp.remainingCents)
                    + " · 日均可花 " + PaymentParser.formatMoney(bp.dailyAllowanceCents);
            budgetRow.addView(Ui.text(this, leftText, 12, Color.argb(235, 255, 255, 255), Typeface.NORMAL),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            budgetRow.addView(Ui.text(this, bp.percent + "%", 12, Color.WHITE, Typeface.BOLD));
            hero.addView(budgetRow);
            hero.addView(Ui.spacer(this, 6));

            LinearLayout track = new LinearLayout(this);
            track.setOrientation(LinearLayout.HORIZONTAL);
            track.setBackground(Ui.bg(this, Color.argb(60, 255, 255, 255), 999));
            int pct = Math.max(2, Math.min(100, bp.percent));
            View fill = new View(this);
            fill.setBackground(Ui.bg(this, bp.overBudget ? Color.rgb(254, 202, 202) : Color.WHITE, 999));
            track.addView(fill, new LinearLayout.LayoutParams(0, Ui.dp(this, 5), pct));
            track.addView(new View(this), new LinearLayout.LayoutParams(0, Ui.dp(this, 5), 100 - pct));
            hero.addView(track);
        }

        contentContainer.addView(hero);
    }

    private LinearLayout heroMetric(String label, String value) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 12), 0);
        box.addView(Ui.text(this, label, 11, Color.argb(195, 255, 255, 255), Typeface.NORMAL));
        box.addView(Ui.spacer(this, 3));
        box.addView(Ui.text(this, value, 16, Color.WHITE, Typeface.BOLD));
        box.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return box;
    }

    private void addPendingConfirmBanner() {
        int pendingCount = store.pendingCount();
        if (pendingCount <= 0) return;
        List<Transaction> pendingList = store.pendingTransactions(1);
        if (pendingList.isEmpty()) return;
        final Transaction latest = pendingList.get(0);

        LinearLayout banner = Ui.row(this);
        banner.setBackground(Ui.strokeBg(this, Ui.PENDING_BG, 16, Ui.PENDING_BORDER));
        banner.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, Ui.dp(this, 10));
        banner.setLayoutParams(lp);
        banner.setOnClickListener(v -> startActivity(QuickConfirmActivity.intentForQueue(this, latest.id)));

        TextView icon = Ui.text(this, "✨", 18, Ui.PENDING_AMBER, Typeface.NORMAL);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(Ui.bg(this, Color.rgb(254, 243, 199), 999));
        banner.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.addView(Ui.text(this, pendingCount + " 笔自动记账待确认用途", 14, Ui.PENDING_AMBER, Typeface.BOLD));
        info.addView(Ui.spacer(this, 3));
        String sign = ("income".equals(latest.type) || "refund".equals(latest.type)) ? "+" : "-";
        String preview = (latest.accountName == null ? "" : latest.accountName) + " "
                + sign + "¥" + PaymentParser.formatMoney(latest.amountCents) + " · 点击连续确认";
        info.addView(Ui.text(this, preview, 12, Ui.INK_SUB, Typeface.NORMAL));
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        infoLp.setMargins(Ui.dp(this, 10), 0, Ui.dp(this, 8), 0);
        banner.addView(info, infoLp);

        TextView go = Ui.chip(this, "去确认", Color.WHITE, Ui.PENDING_AMBER);
        banner.addView(go);

        contentContainer.addView(banner);
    }

    private void addQuickActionStrip() {
        LinearLayout row = Ui.row(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, Ui.dp(this, 12));
        row.setLayoutParams(lp);

        row.addView(quickPill("支出", Ui.WARNING, Ui.EXPENSE_BG, v -> startActivity(addBillIntent("expense"))));
        row.addView(quickPill("收入", Ui.SUCCESS, Ui.INCOME_BG, v -> startActivity(addBillIntent("income"))));
        row.addView(quickPill("转账", Ui.TRANSFER, Ui.TRANSFER_BG, v -> startActivity(addBillIntent("transfer"))));
        row.addView(quickPill("✨智能记", Ui.ACCENT, Ui.ACCENT_SOFT, v -> showSmartQuickEntryDialog()));
        contentContainer.addView(row);
    }

    private TextView quickPill(String label, int textColor, int bgColor, View.OnClickListener listener) {
        TextView btn = Ui.text(this, label, 13, textColor, Typeface.BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(Ui.bg(this, bgColor, 12));
        btn.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1);
        lp.setMargins(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        btn.setLayoutParams(lp);
        return btn;
    }

    private void setBillFilter(String filter) {
        if (filter == null || filter.equals(billFilter)) return;
        billFilter = filter;
        refresh();
    }

    private void addBillFilterBar() {
        LinearLayout bar = Ui.row(this);
        bar.setBackground(Ui.strokeBg(this, Ui.PANEL, 14, Ui.LINE));
        bar.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, Ui.dp(this, 10));
        bar.setLayoutParams(lp);

        String[][] items = {
                {FILTER_ALL, "总账"},
                {FILTER_EXPENSE, "支出"},
                {FILTER_INCOME, "收入"},
                {FILTER_TRANSFER, "转账"},
                {FILTER_REFUND, "退款"}
        };
        for (String[] item : items) {
            final String code = item[0];
            boolean active = code.equals(billFilter);
            int activeBg = FILTER_EXPENSE.equals(code) ? Ui.WARNING
                    : (FILTER_INCOME.equals(code) ? Ui.SUCCESS
                    : (FILTER_TRANSFER.equals(code) ? Ui.TRANSFER
                    : (FILTER_REFUND.equals(code) ? Ui.ACCENT_DARK : Ui.ACCENT)));
            TextView pill = Ui.text(this, item[1], 13, active ? Color.WHITE : Ui.INK_SUB,
                    active ? Typeface.BOLD : Typeface.NORMAL);
            pill.setGravity(Gravity.CENTER);
            pill.setBackground(active ? Ui.bg(this, activeBg, 10) : null);
            pill.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            pill.setOnClickListener(v -> setBillFilter(code));
            bar.addView(pill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        contentContainer.addView(bar);
    }

    private boolean matchesBillFilter(Transaction tx) {
        if (tx == null) return false;
        if (FILTER_ALL.equals(billFilter)) return true;
        return billFilter.equals(tx.type);
    }

    private void addDailyGroupedBills() {
        long[] range = selectedMonthRange();
        List<Transaction> allMonthTxs = store.between(range[0], range[1]);
        List<Transaction> monthTxs = new ArrayList<>();
        long filteredSum = 0L;
        long monthRefundSum = 0L;
        for (Transaction tx : allMonthTxs) {
            if ("refund".equals(tx.type)) {
                monthRefundSum += tx.amountCents;
            }
            if (matchesBillFilter(tx)) {
                monthTxs.add(tx);
                filteredSum += tx.amountCents;
            }
        }

        if (!FILTER_ALL.equals(billFilter)) {
            LinearLayout strip = Ui.row(this);
            strip.setBackground(Ui.bg(this, Ui.PANEL, 12));
            strip.setPadding(Ui.dp(this, 14), Ui.dp(this, 9), Ui.dp(this, 14), Ui.dp(this, 9));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.setMargins(0, 0, 0, Ui.dp(this, 10));
            strip.setLayoutParams(slp);

            String label;
            int color;
            if (FILTER_EXPENSE.equals(billFilter)) {
                label = "支出 " + monthTxs.size() + " 笔 · 原始 ¥" + PaymentParser.formatMoney(filteredSum)
                        + (monthRefundSum > 0
                        ? (" · 净支出 " + formatYuanSigned(filteredSum - monthRefundSum))
                        : "");
                color = Ui.WARNING;
            } else if (FILTER_INCOME.equals(billFilter)) {
                label = "收入 " + monthTxs.size() + " 笔 · 合计 " + formatYuanSigned(filteredSum);
                color = filteredSum >= 0 ? Ui.SUCCESS : Ui.WARNING;
            } else if (FILTER_TRANSFER.equals(billFilter)) {
                label = "内部转账 " + monthTxs.size() + " 笔 · 合计 ¥" + PaymentParser.formatMoney(filteredSum) + "（不计收支）";
                color = Ui.TRANSFER;
            } else {
                label = "退款 " + monthTxs.size() + " 笔 · 冲减支出 ¥" + PaymentParser.formatMoney(filteredSum);
                color = Ui.ACCENT_DARK;
            }
            strip.addView(Ui.text(this, label, 12, color, Typeface.BOLD),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            contentContainer.addView(strip);
        }

        if (monthTxs.isEmpty()) {
            LinearLayout emptyCard = Ui.card(this);
            emptyCard.setGravity(Gravity.CENTER);
            emptyCard.setPadding(Ui.dp(this, 24), Ui.dp(this, 36), Ui.dp(this, 24), Ui.dp(this, 36));
            emptyCard.addView(Ui.text(this, "📒", 34, Ui.MUTED, Typeface.NORMAL));
            emptyCard.addView(Ui.spacer(this, 10));
            String emptyMsg = FILTER_ALL.equals(billFilter) ? "本月还没有账单记录"
                    : ("本月还没有" + filterLabel(billFilter) + "记录");
            emptyCard.addView(Ui.text(this, emptyMsg, 15, Ui.INK_SUB, Typeface.BOLD));
            emptyCard.addView(Ui.spacer(this, 4));
            emptyCard.addView(Ui.text(this, "点底部 + 记一笔，或切换上方账单分类查看", 12, Ui.MUTED, Typeface.NORMAL));
            contentContainer.addView(emptyCard);
            return;
        }

        // 按日期分组（yyyy-MM-dd）
        SimpleDateFormat keyFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
        SimpleDateFormat dayLabelFmt = new SimpleDateFormat("M月d日 E", Locale.CHINA);
        String todayKey = keyFmt.format(Calendar.getInstance().getTime());

        Map<String, List<Transaction>> grouped = new LinkedHashMap<>();
        for (Transaction tx : monthTxs) {
            String key = keyFmt.format(tx.occurredAt);
            List<Transaction> list = grouped.get(key);
            if (list == null) {
                list = new ArrayList<>();
                grouped.put(key, list);
            }
            list.add(tx);
        }

        for (Map.Entry<String, List<Transaction>> entry : grouped.entrySet()) {
            List<Transaction> dayList = entry.getValue();
            long dayGrossExpense = 0;
            long dayRefund = 0;
            long dayIncome = 0;
            long dayTransfer = 0;
            for (Transaction t : dayList) {
                if ("expense".equals(t.type)) dayGrossExpense += t.amountCents;
                else if ("refund".equals(t.type)) dayRefund += t.amountCents;
                else if ("income".equals(t.type)) dayIncome += t.amountCents;
                else if ("transfer".equals(t.type)) dayTransfer += t.amountCents;
            }
            long dayNetExpense = dayGrossExpense - dayRefund;

            LinearLayout dayCard = Ui.card(this);
            dayCard.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 6));

            LinearLayout dayHeader = Ui.row(this);
            dayHeader.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 8));
            String dateTitle = dayLabelFmt.format(dayList.get(0).occurredAt);
            if (todayKey.equals(entry.getKey())) {
                dateTitle = dateTitle + " · 今天";
            }
            dayHeader.addView(Ui.text(this, dateTitle, 12, Ui.INK_SUB, Typeface.BOLD),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            StringBuilder summary = new StringBuilder();
            if (FILTER_TRANSFER.equals(billFilter)) {
                summary.append("转 ").append(PaymentParser.formatMoney(dayTransfer));
            } else if (FILTER_REFUND.equals(billFilter)) {
                summary.append("退 ").append(PaymentParser.formatMoney(dayRefund));
            } else if (FILTER_INCOME.equals(billFilter)) {
                summary.append("收 ").append(TransactionStore.formatMoneySigned(dayIncome));
            } else if (FILTER_EXPENSE.equals(billFilter)) {
                summary.append("支 ").append(PaymentParser.formatMoney(dayGrossExpense));
            } else {
                if (dayGrossExpense > 0 || dayNetExpense != 0) {
                    if (dayGrossExpense == 0 && dayRefund > 0) {
                        summary.append("退 ").append(PaymentParser.formatMoney(dayRefund));
                    } else {
                        summary.append("支 ").append(TransactionStore.formatMoneySigned(dayNetExpense));
                    }
                }
                if (dayIncome != 0) {
                    if (summary.length() > 0) summary.append("  ");
                    summary.append("收 ").append(TransactionStore.formatMoneySigned(dayIncome));
                }
            }
            dayHeader.addView(Ui.text(this, summary.toString(), 12, Ui.MUTED, Typeface.NORMAL));
            dayCard.addView(dayHeader);

            for (int i = 0; i < dayList.size(); i++) {
                dayCard.addView(Ui.line(this));
                dayCard.addView(billRow(dayList.get(i)));
            }
            contentContainer.addView(dayCard);
        }
    }

    private String filterLabel(String code) {
        if (FILTER_EXPENSE.equals(code)) return "支出";
        if (FILTER_INCOME.equals(code)) return "收入";
        if (FILTER_TRANSFER.equals(code)) return "转账";
        if (FILTER_REFUND.equals(code)) return "退款";
        return "总账";
    }

    private static String formatYuanSigned(long cents) {
        return cents < 0
                ? ("-¥ " + PaymentParser.formatMoney(Math.abs(cents)))
                : ("¥ " + PaymentParser.formatMoney(cents));
    }

    private LinearLayout billRow(final Transaction tx) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 11), 0, Ui.dp(this, 11));
        Ui.rippleMasked(row);
        row.setOnClickListener(v -> openTransaction(tx));

        String iconKey = (tx.confirmTag != null && !tx.confirmTag.isEmpty()) ? tx.confirmTag : tx.category;
        if ("transfer".equals(tx.type)) {
            iconKey = ("买金".equals(tx.category) || "卖金".equals(tx.category)) ? tx.category : "转账";
        } else if ("adjustment".equals(tx.type)) {
            iconKey = "平账";
        }

        TextView icon = Ui.text(this, Ui.categoryEmoji(iconKey), 18, Ui.INK, Typeface.NORMAL);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(Ui.bg(this, Ui.categoryPastelBg(iconKey), 999));
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);

        LinearLayout titleRow = Ui.row(this);
        TextView titleTv = Ui.text(this, billTitle(tx), 15, Ui.INK, Typeface.BOLD);
        titleTv.setSingleLine(true);
        titleRow.addView(titleTv);

        if (tx.confirmStatus == Transaction.CONFIRM_PENDING) {
            TextView pendingPill = Ui.text(this, "待确认", 10, Ui.PENDING_AMBER, Typeface.BOLD);
            pendingPill.setBackground(Ui.bg(this, Ui.PENDING_BG, 6));
            pendingPill.setPadding(Ui.dp(this, 6), Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 2));
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pLp.setMargins(Ui.dp(this, 6), 0, 0, 0);
            titleRow.addView(pendingPill, pLp);
        }
        info.addView(titleRow);
        info.addView(Ui.spacer(this, 4));

        TextView subTv = Ui.text(this, billSubTitle(tx), 12, Ui.MUTED, Typeface.NORMAL);
        subTv.setSingleLine(true);
        info.addView(subTv);

        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        infoLp.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
        row.addView(info, infoLp);

        TextView amount = Ui.text(this, billAmount(tx), 16, billColor(tx), Typeface.BOLD);
        amount.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        row.addView(amount);
        return row;
    }

    private void openTransaction(Transaction tx) {
        if (TransactionStore.isGoldProfitTransaction(tx)) {
            long sellTxId = TransactionStore.goldParentSellTxId(tx);
            if (sellTxId > 0) {
                Toast.makeText(this, "正在打开关联卖金账单（收益随卖金自动核算）", Toast.LENGTH_SHORT).show();
                startActivity(EditTransactionActivity.intentForTransaction(this, sellTxId));
            } else {
                new AlertDialog.Builder(this)
                        .setTitle("黄金平仓收益明细")
                        .setMessage((tx.note == null || tx.note.isEmpty() ? tx.category : tx.note)
                                + "\n\n该笔收益由黄金卖出平仓自动核算，不影响资金账户余额。")
                        .setPositiveButton("知道了", null)
                        .show();
            }
            return;
        }
        if (tx.confirmStatus == Transaction.CONFIRM_PENDING) {
            startActivity(QuickConfirmActivity.intentForTransaction(this, tx.id));
            return;
        }
        if ("income".equals(tx.type) || "expense".equals(tx.type)
                || "refund".equals(tx.type) || "transfer".equals(tx.type)) {
            startActivity(EditTransactionActivity.intentForTransaction(this, tx.id));
        } else if ("adjustment".equals(tx.type)) {
            startActivity(AdjustBalanceActivity.intentForAccount(this, tx.accountName));
        }
    }

    // ── Tab 1: 资产 ──

    private void addAssetHeroCard() {
        long totalAssets = store.totalByKind("asset");
        long totalLiabilities = Math.abs(store.totalByKind("liability"));
        long netAssets = totalAssets - totalLiabilities;
        List<Account> accounts = store.accounts();
        final boolean allHidden = PrefsManager.areAllBalancesHidden(this, accounts);

        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setBackground(Ui.gradientBg(this, Color.rgb(30, 64, 175), Ui.ACCENT, 20));
        hero.setPadding(Ui.dp(this, 20), Ui.dp(this, 18), Ui.dp(this, 20), Ui.dp(this, 18));
        if (Build.VERSION.SDK_INT >= 21) {
            hero.setElevation(Ui.dp(this, 3));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, Ui.dp(this, 12));
        hero.setLayoutParams(lp);

        LinearLayout header = Ui.row(this);
        header.addView(Ui.text(this, "净资产 (元)", 13, Color.argb(215, 255, 255, 255), Typeface.NORMAL),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView hideBtn = Ui.text(this, allHidden ? "显示" : "隐藏", 12, Color.WHITE, Typeface.BOLD);
        hideBtn.setBackground(Ui.bg(this, Color.argb(46, 255, 255, 255), 999));
        hideBtn.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
        hideBtn.setOnClickListener(v -> {
            List<Account> fresh = store.accounts();
            if (PrefsManager.areAllBalancesHidden(MainActivity.this, fresh)) {
                PrefsManager.showAllBalances(MainActivity.this);
            } else {
                PrefsManager.hideAllBalances(MainActivity.this, fresh);
            }
            refresh();
        });
        header.addView(hideBtn);
        header.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));

        TextView adjustBtn = Ui.text(this, "平账", 12, Color.WHITE, Typeface.BOLD);
        adjustBtn.setBackground(Ui.bg(this, Color.argb(46, 255, 255, 255), 999));
        adjustBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));
        adjustBtn.setOnClickListener(v -> startActivity(new Intent(this, AdjustBalanceActivity.class)));
        header.addView(adjustBtn);
        hero.addView(header);
        hero.addView(Ui.spacer(this, 8));

        String netText = allHidden ? "****" : TransactionStore.formatMoneySigned(netAssets);
        hero.addView(Ui.text(this, netText, 34, Color.WHITE, Typeface.BOLD));
        hero.addView(Ui.spacer(this, 14));

        LinearLayout sub = Ui.row(this);
        sub.addView(heroMetric("总资产", allHidden ? "****" : TransactionStore.formatMoneySigned(totalAssets)));
        View divider = new View(this);
        divider.setBackgroundColor(Color.argb(55, 255, 255, 255));
        sub.addView(divider, new LinearLayout.LayoutParams(Ui.dp(this, 1), Ui.dp(this, 26)));
        sub.addView(heroMetric("总负债", allHidden ? "****" : (totalLiabilities == 0 ? "0.00" : TransactionStore.formatMoneySigned(totalLiabilities))));
        hero.addView(sub);

        contentContainer.addView(hero);
        addInvestmentCard(allHidden);
    }

    private void addInvestmentCard(boolean hideValues) {
        long totalVal = store.totalInvestmentValueCents(null);
        long totalProfit = store.totalInvestmentProfitCents(null);
        long fundVal = store.totalInvestmentValueCents("fund");
        long goldVal = store.totalInvestmentValueCents("gold");
        InvestmentHolding yuebao = store.yuebaoHolding();
        long alipayVal = store.accountBalanceCents(TransactionStore.ALIPAY_BALANCE_ACCOUNT);

        boolean hideFund = hideValues || PrefsManager.isAccountBalanceHidden(this, TransactionStore.INVESTMENT_FUND_ACCOUNT);
        boolean hideGold = hideValues
                || PrefsManager.isAccountBalanceHidden(this, TransactionStore.INVESTMENT_GOLD_ACCOUNT)
                || PrefsManager.isAccountBalanceHidden(this, "京东黄金");
        boolean hideAlipay = hideValues || PrefsManager.isAccountBalanceHidden(this, TransactionStore.ALIPAY_BALANCE_ACCOUNT);
        boolean hideTotal = hideFund || hideGold;

        LinearLayout card = Ui.card(this);
        card.setOnClickListener(v -> startActivity(new Intent(this, InvestmentActivity.class)));

        LinearLayout header = Ui.row(this);
        header.addView(Ui.text(this, "🪙 基金、黄金与余额宝", 16, Ui.INK, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView enter = Ui.text(this, "管理 / 接口 ›", 12, Ui.ACCENT, Typeface.BOLD);
        enter.setBackground(Ui.bg(this, Ui.ACCENT_SOFT, 999));
        enter.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
        header.addView(enter);
        card.addView(header);
        card.addView(Ui.spacer(this, 10));

        LinearLayout row = Ui.row(this);
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(Ui.text(this, hideTotal ? "****" : ("¥ " + PaymentParser.formatMoney(totalVal)), 22, Ui.INK, Typeface.BOLD));
        left.addView(Ui.spacer(this, 3));
        String fundStr = hideFund ? "基金 ****" : ("基金 ¥" + PaymentParser.formatMoney(fundVal));
        String goldStr = hideGold ? "黄金交易池 ****" : ("黄金交易池 ¥" + PaymentParser.formatMoney(goldVal));
        left.addView(Ui.text(this, fundStr + " · " + goldStr, 11, Ui.MUTED, Typeface.NORMAL));
        if (yuebao != null) {
            left.addView(Ui.spacer(this, 2));
            long estDaily = yuebao.estimatedDailyYieldCents(alipayVal);
            String ybLine = hideAlipay
                    ? String.format(Locale.CHINA, "余额宝 **** · 7日年化 %.4f%%", yuebao.dailyChangePct)
                    : String.format(Locale.CHINA, "余额宝 ¥%s · 7日年化 %.4f%% · 日收约 ¥%s",
                            PaymentParser.formatMoney(alipayVal), yuebao.dailyChangePct, PaymentParser.formatMoney(estDaily));
            left.addView(Ui.text(this, ybLine, 11, Ui.ACCENT_DARK, Typeface.NORMAL));
        }
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        boolean positive = totalProfit >= 0;
        String profitText = hideTotal ? "****" : ((positive ? "+" : "-") + "¥" + PaymentParser.formatMoney(Math.abs(totalProfit)));
        TextView profitBadge = Ui.chip(this, "盈亏 " + profitText,
                positive ? Ui.WARNING : Ui.SUCCESS,
                positive ? Ui.EXPENSE_BG : Ui.INCOME_BG);
        row.addView(profitBadge);
        card.addView(row);

        contentContainer.addView(card);
    }

    private void addAccountsCard() {
        LinearLayout card = Ui.card(this);
        LinearLayout header = Ui.row(this);
        header.addView(Ui.text(this, "资金账户", 16, Ui.INK, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView addBtn = Ui.text(this, "+ 添加", 13, Ui.ACCENT, Typeface.BOLD);
        addBtn.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
        addBtn.setOnClickListener(v -> startActivity(new Intent(this, AddAccountActivity.class)));
        header.addView(addBtn);

        TextView removeBtn = Ui.text(this, "隐藏", 13, Ui.MUTED, Typeface.BOLD);
        removeBtn.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        removeBtn.setOnClickListener(v -> startActivity(new Intent(this, RemoveAccountActivity.class)));
        header.addView(removeBtn);

        card.addView(header);
        card.addView(Ui.spacer(this, 6));

        List<Account> accounts = store.accounts();
        for (int i = 0; i < accounts.size(); i++) {
            card.addView(Ui.line(this));
            card.addView(accountRow(accounts.get(i)));
        }
        contentContainer.addView(card);
    }

    private LinearLayout accountRow(final Account account) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        row.setOnClickListener(v -> {
            if ("京东基金".equals(account.name) || "黄金交易池".equals(account.name) || "京东黄金".equals(account.name)) {
                startActivity(new Intent(this, InvestmentActivity.class));
            } else {
                startActivity(AdjustBalanceActivity.intentForAccount(this, account.name));
            }
        });

        TextView icon = Ui.text(this, accountInitial(account.name), 15, Color.WHITE, Typeface.BOLD);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(Ui.bg(this, accountColor(account.name), 12));
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38)));

        LinearLayout nameBox = new LinearLayout(this);
        nameBox.setOrientation(LinearLayout.VERTICAL);
        nameBox.addView(Ui.text(this, account.name, 15, Ui.INK, Typeface.BOLD));
        if (TransactionStore.ALIPAY_BALANCE_ACCOUNT.equals(account.name)) {
            InvestmentHolding yuebao = store.yuebaoHolding();
            if (yuebao != null) {
                nameBox.addView(Ui.text(this,
                        String.format(Locale.CHINA, "余额宝 · %s · 年化 %.4f%%", yuebao.name, yuebao.dailyChangePct),
                        11, Ui.MUTED, Typeface.NORMAL));
            }
        }
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        nameLp.setMargins(Ui.dp(this, 12), 0, 0, 0);
        row.addView(nameBox, nameLp);

        boolean hidden = PrefsManager.isAccountBalanceHidden(this, account.name);
        String balanceText = hidden ? "****" : TransactionStore.formatMoneySigned(account.balanceCents);
        TextView balance = Ui.text(this, balanceText, 16, hidden ? Ui.MUTED : Ui.INK, Typeface.BOLD);
        row.addView(balance);

        TextView eye = Ui.text(this, hidden ? "显" : "隐", 11, Ui.MUTED, Typeface.NORMAL);
        eye.setBackground(Ui.bg(this, Ui.CHIP_BG, 6));
        eye.setPadding(Ui.dp(this, 6), Ui.dp(this, 3), Ui.dp(this, 6), Ui.dp(this, 3));
        LinearLayout.LayoutParams eyeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        eyeLp.setMargins(Ui.dp(this, 8), 0, 0, 0);
        eye.setOnClickListener(v -> {
            PrefsManager.toggleAccountBalanceHidden(MainActivity.this, account.name);
            refresh();
        });
        row.addView(eye, eyeLp);
        return row;
    }

    private void addAutoBookkeepingCard() {
        LinearLayout smartCard = Ui.card(this);
        smartCard.setOnClickListener(v -> startActivity(new Intent(this, SmartCenterActivity.class)));
        LinearLayout sRow = Ui.row(this);
        TextView sBadge = Ui.text(this, "🧠", 18, Ui.ACCENT, Typeface.NORMAL);
        sBadge.setGravity(Gravity.CENTER);
        sBadge.setBackground(Ui.bg(this, Ui.ACCENT_SOFT, 12));
        sRow.addView(sBadge, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        LinearLayout sInfo = new LinearLayout(this);
        sInfo.setOrientation(LinearLayout.VERTICAL);
        sInfo.addView(Ui.text(this, "智能中心", 15, Ui.INK, Typeface.BOLD));
        sInfo.addView(Ui.spacer(this, 3));
        sInfo.addView(Ui.text(this, "本月消费洞察 · 自定义规则 · 屏蔽名单", 12, Ui.MUTED, Typeface.NORMAL));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        slp.setMargins(Ui.dp(this, 12), 0, 0, 0);
        sRow.addView(sInfo, slp);
        sRow.addView(Ui.text(this, "›", 22, Ui.MUTED, Typeface.NORMAL));
        smartCard.addView(sRow);
        contentContainer.addView(smartCard);

        LinearLayout card = Ui.card(this);
        card.setOnClickListener(v -> startActivity(new Intent(this, AutoLogActivity.class)));

        LinearLayout row = Ui.row(this);
        TextView badge = Ui.text(this, "🤖", 18, Ui.ACCENT, Typeface.NORMAL);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(Ui.bg(this, Ui.ACCENT_SOFT, 12));
        row.addView(badge, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.addView(Ui.text(this, "智能自动记账日志", 15, Ui.INK, Typeface.BOLD));
        info.addView(Ui.spacer(this, 3));
        info.addView(Ui.text(this, "查看识别记录 · 一键补录或屏蔽误报应用", 12, Ui.MUTED, Typeface.NORMAL));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        lp.setMargins(Ui.dp(this, 12), 0, 0, 0);
        row.addView(info, lp);

        row.addView(Ui.text(this, "›", 22, Ui.MUTED, Typeface.NORMAL));
        card.addView(row);
        contentContainer.addView(card);
    }

    private void showSmartQuickEntryDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 18), Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 6));

        LinearLayout topRow = Ui.row(this);
        topRow.addView(Ui.text(this, "输入一句话或粘贴短信/订单自动解析", 12, Ui.MUTED, Typeface.NORMAL),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView pasteBtn = Ui.text(this, "📋 识别剪贴板", 12, Ui.ACCENT, Typeface.BOLD);
        pasteBtn.setBackground(Ui.bg(this, Ui.ACCENT_SOFT, 999));
        pasteBtn.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
        topRow.addView(pasteBtn);
        box.addView(topRow);
        box.addView(Ui.spacer(this, 10));

        EditText input = new EditText(this);
        input.setHint("如：中午招行吃麦当劳 32.5\n或：交行转招行 2000 / 昨晚微信打车 18");
        input.setTextSize(14);
        input.setTextColor(Ui.INK);
        input.setHintTextColor(Ui.MUTED);
        input.setMinLines(2);
        input.setMaxLines(4);
        input.setBackground(Ui.strokeBg(this, Ui.PAPER_LIGHT, 12, Ui.BORDER));
        input.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        box.addView(input);
        box.addView(Ui.spacer(this, 10));

        TextView preview = Ui.text(this, "等待输入金额与内容…", 13, Ui.MUTED, Typeface.NORMAL);
        preview.setBackground(Ui.bg(this, Ui.CHIP_BG, 12));
        preview.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        box.addView(preview, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final SmartTextBillParser.ParsedBill[] current = {null};
        Runnable updatePreview = () -> {
            SmartTextBillParser.ParsedBill parsed = SmartTextBillParser.parse(
                    this, store, input.getText().toString(), System.currentTimeMillis());
            current[0] = parsed;
            if (!parsed.valid) {
                preview.setTextColor(Ui.MUTED);
                preview.setBackground(Ui.bg(this, Ui.CHIP_BG, 12));
                preview.setText("未能识别金额，请包含数字，例如：招行午饭 25.5");
                return;
            }
            preview.setTextColor(Ui.INK);
            preview.setBackground(Ui.strokeBg(this, Ui.ACCENT_SOFT, 12, Ui.ACCENT_LIGHT));
            String typeStr = "transfer".equals(parsed.type) ? "转账"
                    : ("refund".equals(parsed.type) ? "退款"
                    : ("income".equals(parsed.type) ? "收入" : "支出"));
            String accStr = "transfer".equals(parsed.type)
                    ? (parsed.accountName + " → " + parsed.targetAccountName)
                    : parsed.accountName;
            String catStr = (parsed.confirmTag != null && !parsed.confirmTag.isEmpty() && !parsed.confirmTag.equals(parsed.category))
                    ? (parsed.category + " · " + parsed.confirmTag)
                    : parsed.category;
            String dateStr = new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(parsed.occurredAt);
            preview.setText("✓ " + typeStr + " ¥" + PaymentParser.formatMoney(parsed.amountCents)
                    + "\n账户：" + accStr + "  |  分类：" + catStr
                    + "\n时间：" + dateStr + (parsed.merchant.isEmpty() ? "" : ("  |  商户：" + parsed.merchant)));
        };

        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) { updatePreview.run(); }
        });

        pasteBtn.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) {
                Toast.makeText(this, "剪贴板为空", Toast.LENGTH_SHORT).show();
                return;
            }
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() <= 0) {
                Toast.makeText(this, "剪贴板为空", Toast.LENGTH_SHORT).show();
                return;
            }
            CharSequence text = clip.getItemAt(0).coerceToText(this);
            String str = text == null ? "" : text.toString().trim();
            if (str.isEmpty()) {
                Toast.makeText(this, "剪贴板没有可识别文字", Toast.LENGTH_SHORT).show();
                return;
            }
            input.setText(str);
            input.setSelection(str.length());
        });

        new AlertDialog.Builder(this)
                .setTitle("✨ 智能一句话记账")
                .setView(box)
                .setPositiveButton("确认记账", (dialog, which) -> {
                    SmartTextBillParser.ParsedBill parsed = current[0];
                    if (parsed == null || !parsed.valid) {
                        Toast.makeText(this, "未识别到有效金额", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    long savedId;
                    if ("transfer".equals(parsed.type)) {
                        savedId = store.transfer(parsed.accountName, parsed.targetAccountName,
                                parsed.amountCents, parsed.note, parsed.occurredAt);
                    } else {
                        Transaction tx = new Transaction();
                        tx.type = parsed.type;
                        tx.amountCents = parsed.amountCents;
                        tx.sourceApp = "智能记";
                        tx.accountName = parsed.accountName;
                        tx.category = parsed.category;
                        tx.confirmTag = parsed.confirmTag;
                        tx.tags = parsed.confirmTag;
                        tx.merchant = parsed.merchant;
                        tx.note = parsed.note;
                        tx.rawText = parsed.note;
                        tx.occurredAt = parsed.occurredAt;
                        tx.createdAt = System.currentTimeMillis();
                        tx.confirmStatus = Transaction.CONFIRM_CONFIRMED;
                        if ("refund".equals(tx.type)) {
                            Transaction orig = store.findRefundOriginalCandidate(
                                    tx.accountName, tx.amountCents, tx.merchant, tx.occurredAt);
                            if (orig != null) {
                                tx.refundOriginalId = orig.id;
                                if (orig.category != null && !orig.category.isEmpty() && !"其它".equals(orig.category)) {
                                    tx.category = orig.category;
                                }
                            }
                        }
                        savedId = store.insert(tx);
                        if (savedId > 0) {
                            store.learnFromEdit(tx);
                            if ("expense".equals(tx.type)) {
                                AutoSaveManager.checkBudgetAlerts(this, store, tx);
                            }
                        }
                    }
                    if (savedId > 0) {
                        AutoSaveManager.refreshWidgets(this);
                        refresh();
                        Toast.makeText(this, "已记账 ¥" + PaymentParser.formatMoney(parsed.amountCents), Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "保存失败，请检查账户设置", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ── 侧边抽屉（钱迹清新风） ──

    private void showDrawer() {
        if (drawerDialog != null && drawerDialog.isShowing()) return;
        Dialog dialog = new Dialog(this);
        drawerDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (drawerDialog == d) drawerDialog = null;
        });
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);

        int drawerWidth = (int) (getResources().getDisplayMetrics().widthPixels * 0.76f);
        ScrollView drawerScroll = new ScrollView(this);
        drawerScroll.setBackgroundColor(Ui.PANEL);
        drawerScroll.setFillViewport(true);
        root.addView(drawerScroll, new LinearLayout.LayoutParams(drawerWidth, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout drawer = new LinearLayout(this);
        drawer.setOrientation(LinearLayout.VERTICAL);
        drawer.setBackgroundColor(Ui.PANEL);
        drawer.setPadding(Ui.dp(this, 22), Ui.statusBarHeight(this) + Ui.dp(this, 24), Ui.dp(this, 20), Ui.dp(this, 24));
        Ui.applyBottomNavInset(drawer, 24);
        drawerScroll.addView(drawer, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Drawable avatarDrawable = PrefsManager.loadAvatarDrawable(this, 60);
        if (avatarDrawable != null) {
            ImageView avatar = new ImageView(this);
            avatar.setImageDrawable(avatarDrawable);
            avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            avatar.setClipToOutline(true);
            avatar.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override
                public void getOutline(View v, android.graphics.Outline outline) {
                    outline.setOval(0, 0, v.getWidth(), v.getHeight());
                }
            });
            drawer.addView(avatar, new LinearLayout.LayoutParams(Ui.dp(this, 60), Ui.dp(this, 60)));
        } else {
            TextView avatar = Ui.text(this, "夢", 24, Color.WHITE, Typeface.BOLD);
            avatar.setGravity(Gravity.CENTER);
            avatar.setBackground(Ui.gradientBg(this, Ui.ACCENT_LIGHT, Ui.ACCENT, 999));
            drawer.addView(avatar, new LinearLayout.LayoutParams(Ui.dp(this, 60), Ui.dp(this, 60)));
        }
        drawer.addView(Ui.spacer(this, 12));
        drawer.addView(Ui.text(this, PrefsManager.getDisplayName(this), 22, Ui.INK, Typeface.BOLD));
        drawer.addView(Ui.spacer(this, 4));
        drawer.addView(Ui.text(this, PrefsManager.getSignature(this), 13, Ui.MUTED, Typeface.NORMAL));
        drawer.addView(Ui.spacer(this, 16));
        drawer.addView(Ui.line(this));
        drawer.addView(Ui.spacer(this, 14));

        drawer.addView(drawerSection("记账视图"));
        drawer.addView(drawerItem("📅", "日历账单", v -> { dialog.dismiss(); startActivity(new Intent(this, CalendarActivity.class)); }));
        drawer.addView(drawerItem("📊", "图表统计", v -> { dialog.dismiss(); startActivity(new Intent(this, StatsActivity.class)); }));
        drawer.addView(drawerItem("🔍", "搜索账单", v -> { dialog.dismiss(); startActivity(new Intent(this, SearchActivity.class)); }));
        drawer.addView(Ui.spacer(this, 10));

        drawer.addView(drawerSection("管理与智能"));
        drawer.addView(drawerItem("🧠", "智能中心（洞察/规则）", v -> { dialog.dismiss(); startActivity(new Intent(this, SmartCenterActivity.class)); }));
        drawer.addView(drawerItem("💰", "预算管理", v -> { dialog.dismiss(); startActivity(new Intent(this, BudgetActivity.class)); }));
        drawer.addView(drawerItem("📂", "分类管理", v -> { dialog.dismiss(); startActivity(new Intent(this, CategoryManageActivity.class)); }));
        drawer.addView(drawerItem("🤖", "自动记账日志", v -> { dialog.dismiss(); startActivity(new Intent(this, AutoLogActivity.class)); }));
        drawer.addView(Ui.spacer(this, 10));

        drawer.addView(drawerSection("系统"));
        drawer.addView(drawerItem("⚙️", "设置与数据导出", v -> { dialog.dismiss(); startActivity(new Intent(this, SettingsActivity.class)); }));

        View mask = new View(this);
        mask.setBackgroundColor(Color.argb(110, 15, 23, 42));
        mask.setOnClickListener(v -> dialog.dismiss());
        root.addView(mask, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));

        dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        drawerScroll.setTranslationX(-drawerWidth);
        mask.setAlpha(0f);
        dialog.show();
        drawerScroll.animate().translationX(0f).setDuration(240).start();
        mask.animate().alpha(1f).setDuration(240).start();
    }

    private TextView drawerSection(String title) {
        TextView tv = Ui.text(this, title, 11, Ui.MUTED, Typeface.BOLD);
        tv.setPadding(Ui.dp(this, 6), Ui.dp(this, 4), 0, Ui.dp(this, 6));
        return tv;
    }

    private LinearLayout drawerItem(String emoji, String label, View.OnClickListener listener) {
        LinearLayout row = Ui.row(this);
        row.setPadding(Ui.dp(this, 8), Ui.dp(this, 11), Ui.dp(this, 8), Ui.dp(this, 11));
        Ui.rippleMasked(row);
        row.setOnClickListener(listener);
        TextView icon = Ui.text(this, emoji, 17, Ui.INK, Typeface.NORMAL);
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 30), ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(Ui.text(this, label, 15, Ui.INK, Typeface.NORMAL));
        return row;
    }

    // ── 月份选择弹窗 ──

    private void showMonthPicker() {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.bg(this, Ui.PANEL, 20));
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 18), Ui.dp(this, 20), Ui.dp(this, 18));

        final int[] year = {selectedMonth.get(Calendar.YEAR)};
        LinearLayout yearRow = Ui.row(this);
        TextView prev = Ui.text(this, "‹", 26, Ui.ACCENT, Typeface.BOLD);
        prev.setGravity(Gravity.CENTER);
        TextView yearLabel = Ui.text(this, year[0] + "年", 18, Ui.INK, Typeface.BOLD);
        yearLabel.setGravity(Gravity.CENTER);
        TextView next = Ui.text(this, "›", 26, Ui.ACCENT, Typeface.BOLD);
        next.setGravity(Gravity.CENTER);

        yearRow.addView(prev, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 40)));
        yearRow.addView(yearLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        yearRow.addView(next, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 40)));
        box.addView(yearRow);
        box.addView(Ui.spacer(this, 12));

        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(4);
        int curMonth = selectedMonth.get(Calendar.MONTH);
        int curYear = selectedMonth.get(Calendar.YEAR);
        final TextView[] monthCells = new TextView[12];
        Runnable updateHighlights = () -> {
            for (int m = 0; m < 12; m++) {
                boolean active = (year[0] == curYear && m == curMonth);
                monthCells[m].setTextColor(active ? Color.WHITE : Ui.INK);
                monthCells[m].setBackground(Ui.bg(this, active ? Ui.ACCENT : Ui.CHIP_BG, 12));
            }
        };
        for (int m = 0; m < 12; m++) {
            final int monthIndex = m;
            TextView cell = Ui.text(this, (m + 1) + "月", 14, Ui.INK, Typeface.BOLD);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
            cell.setOnClickListener(v -> {
                selectedMonth.set(Calendar.DAY_OF_MONTH, 1);
                selectedMonth.set(Calendar.YEAR, year[0]);
                selectedMonth.set(Calendar.MONTH, monthIndex);
                dialog.dismiss();
                refresh();
            });
            monthCells[m] = cell;
            GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
            glp.width = 0;
            glp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
            glp.setMargins(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
            grid.addView(cell, glp);
        }
        updateHighlights.run();
        prev.setOnClickListener(v -> { year[0]--; yearLabel.setText(year[0] + "年"); updateHighlights.run(); });
        next.setOnClickListener(v -> { year[0]++; yearLabel.setText(year[0] + "年"); updateHighlights.run(); });
        box.addView(grid);

        dialog.setContentView(box);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.86f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
    }

    // ── 辅助方法 ──

    private Intent addBillIntent(String mode) {
        Intent intent = new Intent(this, AddBillActivity.class);
        intent.putExtra("mode", mode);
        return intent;
    }

    private long[] selectedMonthRange() {
        Calendar cal = (Calendar) selectedMonth.clone();
        cal.set(Calendar.DAY_OF_MONTH, 1);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long start = cal.getTimeInMillis();
        cal.add(Calendar.MONTH, 1);
        return new long[]{start, cal.getTimeInMillis()};
    }

    private boolean isCurrentMonth() {
        Calendar now = Calendar.getInstance();
        return now.get(Calendar.YEAR) == selectedMonth.get(Calendar.YEAR)
                && now.get(Calendar.MONTH) == selectedMonth.get(Calendar.MONTH);
    }

    private String monthTitle() {
        return new SimpleDateFormat("yyyy年M月", Locale.CHINA).format(selectedMonth.getTime());
    }

    private String billTitle(Transaction tx) {
        if ("transfer".equals(tx.type)) {
            if (tx.confirmTag != null && !tx.confirmTag.isEmpty()) return tx.confirmTag;
            if (tx.category != null && !tx.category.isEmpty() && !"转账".equals(tx.category)) return tx.category;
            return "账户转账";
        }
        if ("adjustment".equals(tx.type)) return "资产平账";
        if (tx.confirmTag != null && !tx.confirmTag.isEmpty()) {
            if (tx.category != null && !tx.category.isEmpty() && !tx.category.equals(tx.confirmTag)) {
                return tx.confirmTag + " · " + tx.category;
            }
            return tx.confirmTag;
        }
        return (tx.category == null || tx.category.isEmpty()) ? "其它" : tx.category;
    }

    private String billSubTitle(Transaction tx) {
        String timeStr = new SimpleDateFormat("HH:mm", Locale.CHINA).format(tx.occurredAt);
        if ("transfer".equals(tx.type)) {
            String target = tx.targetAccountName == null ? "" : tx.targetAccountName;
            return tx.accountName + " → " + target + " · " + timeStr;
        }
        StringBuilder sb = new StringBuilder();
        if (tx.note != null && !tx.note.isEmpty() && !tx.note.equals(tx.rawText)) {
            sb.append(tx.note.length() > 16 ? tx.note.substring(0, 16) + "…" : tx.note);
        } else if (tx.merchant != null && !tx.merchant.isEmpty() && !tx.merchant.equals(tx.category)) {
            sb.append(tx.merchant.length() > 16 ? tx.merchant.substring(0, 16) + "…" : tx.merchant);
        }
        if (tx.accountName != null && !tx.accountName.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(tx.accountName);
        }
        if (sb.length() > 0) sb.append(" · ");
        sb.append(timeStr);
        return sb.toString();
    }

    private String billAmount(Transaction tx) {
        if ("income".equals(tx.type)) {
            return tx.amountCents >= 0
                    ? ("+" + PaymentParser.formatMoney(tx.amountCents))
                    : TransactionStore.formatMoneySigned(tx.amountCents);
        }
        if ("refund".equals(tx.type)) {
            return "+" + PaymentParser.formatMoney(tx.amountCents);
        }
        if ("expense".equals(tx.type)) {
            return "-" + PaymentParser.formatMoney(tx.amountCents);
        }
        if ("adjustment".equals(tx.type)) {
            long signedDelta = TransactionStore.parseAdjustmentSignedDelta(tx.note);
            if (signedDelta != 0L) {
                return (signedDelta > 0 ? "+" : "") + TransactionStore.formatMoneySigned(signedDelta);
            }
            return TransactionStore.formatMoneySigned(tx.amountCents);
        }
        return PaymentParser.formatMoney(tx.amountCents);
    }

    private int billColor(Transaction tx) {
        if ("income".equals(tx.type)) return tx.amountCents >= 0 ? Ui.SUCCESS : Ui.WARNING;
        if ("refund".equals(tx.type)) return Ui.SUCCESS;
        if ("expense".equals(tx.type)) return Ui.WARNING;
        if ("transfer".equals(tx.type)) return Ui.TRANSFER;
        return Ui.INK;
    }

    private String accountInitial(String name) {
        if (name == null || name.isEmpty()) return "账";
        if (name.contains("微信")) return "微";
        if (name.contains("支付") || name.contains("余额宝")) return "支";
        if (name.contains("中国银行")) return "中";
        if (name.contains("交通银行")) return "交";
        if (name.contains("招商银行")) return "招";
        if (name.contains("浙商银行")) return "浙";
        if (name.contains("长安通")) return "通";
        return name.substring(0, 1);
    }

    private int accountColor(String name) {
        if (name == null) return Ui.ACCENT;
        if (name.contains("微信")) return Color.rgb(7, 193, 96);
        if (name.contains("支付") || name.contains("余额宝")) return Color.rgb(22, 119, 255);
        if (name.contains("中国银行")) return Color.rgb(183, 28, 28);
        if (name.contains("交通银行")) return Color.rgb(25, 118, 210);
        if (name.contains("招商银行")) return Color.rgb(211, 47, 47);
        if (name.contains("浙商银行")) return Color.rgb(198, 40, 40);
        if (name.contains("长安通")) return Color.rgb(14, 165, 233);
        return Ui.ACCENT;
    }

    private void requestPostNotifications() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 101);
        }
    }
}
