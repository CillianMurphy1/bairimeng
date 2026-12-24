package com.personal.xiaomiledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/**
 * 钱迹风收支统计页：月份切换 + 环形占比图 + 分类支出排行
 */
public class StatsActivity extends Activity {
    private static final String MONTH = "stats_month";
    private static final String CATEGORY = "stats_category";
    private static final String TREND_CATEGORY = "trend_category";
    private static final int[] CHART_COLORS = {
            Color.rgb(42, 123, 246),  // Qianji Blue
            Color.rgb(16, 185, 129),  // Emerald
            Color.rgb(245, 158, 11),  // Amber
            Color.rgb(239, 68, 68),   // Coral Red
            Color.rgb(139, 92, 246),  // Violet
            Color.rgb(14, 165, 233),  // Sky
            Color.rgb(236, 72, 153),  // Pink
            Color.rgb(100, 116, 139), // Slate
            Color.rgb(13, 148, 136)   // Teal
    };

    private TransactionStore store;
    private long assetCents, liabilityCents;
    private long selectedMonth;
    private ExpenseTrend trend;
    private String trendCategory;
    private LinearLayout body;
    private String detailCategory;
    private AlertDialog filterDialog;
    private AlertDialog detailDialog;
    private TextView detailHeader;

    static Intent intentForMonth(Context context, long millis) {
        return new Intent(context, StatsActivity.class).putExtra(MONTH, millis);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        selectedMonth = getIntent().getLongExtra(MONTH, System.currentTimeMillis());
        if (savedInstanceState != null) {
            selectedMonth = savedInstanceState.getLong(MONTH, selectedMonth);
            detailCategory = savedInstanceState.getString(CATEGORY);
            trendCategory = savedInstanceState.getString(TREND_CATEGORY);
        }
        Ui.applyBackground(this);
        store = new TransactionStore(this);
        buildShell();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putLong(MONTH, selectedMonth);
        outState.putString(CATEGORY, detailCategory);
        outState.putString(TREND_CATEGORY, trendCategory);
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 编辑或确认可能把账单移到另一个月，返回时重新取得整个窗口。
        trend = null;
        // 资产快照与月份无关，切月时不重复查询。
        assetCents = store.totalByKind("asset");
        liabilityCents = store.totalByKind("liability");
        render();
    }

    @Override
    protected void onDestroy() {
        if (filterDialog != null) filterDialog.dismiss();
        if (detailDialog != null) detailDialog.dismiss();
        if (store != null) {
            store.close();
        }
        super.onDestroy();
    }

    private void buildShell() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Ui.pageBgColor(this));
        page.addView(Ui.topBar(this, "图表统计", null));

        ScrollView scroll = new ScrollView(this);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 28));
        Ui.applyBottomNavInset(body, 28);
        scroll.addView(body);
        page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(page);
    }

    private void render() {
        body.removeAllViews();
        trend = new ExpenseTrend(selectedMonth, trend, store::expenseBreakdownBetween);
        ExpenseTrend.Month month = trend.selected();

        // 月份切换条
        LinearLayout monthBar = Ui.row(this);
        monthBar.setGravity(Gravity.CENTER);
        monthBar.setBackground(Ui.strokeBg(this, Ui.PANEL, 14, Ui.LINE));
        monthBar.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mbLp.setMargins(0, 0, 0, Ui.dp(this, 12));
        monthBar.setLayoutParams(mbLp);

        TextView prev = Ui.text(this, "‹ 上月", 13, Ui.ACCENT, Typeface.BOLD);
        prev.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        prev.setOnClickListener(v -> { selectedMonth = trend.months[trend.months.length - 2].start; render(); });
        monthBar.addView(prev);

        TextView cur = Ui.text(this, month.label(), 16, Ui.INK, Typeface.BOLD);
        cur.setGravity(Gravity.CENTER);
        monthBar.addView(cur, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView next = Ui.text(this, "下月 ›", 13, Ui.ACCENT, Typeface.BOLD);
        next.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        next.setOnClickListener(v -> { selectedMonth = month.end; render(); });
        monthBar.addView(next);
        body.addView(monthBar);

        ExpenseBreakdown breakdown = month.breakdown;
        long expense = breakdown.netCents;
        long refundTotal = breakdown.refundCents;
        long income = store.sumBetween("income", month.start, month.end);

        // 总览卡片
        LinearLayout summary = Ui.card(this);
        LinearLayout metrics = Ui.row(this);
        metrics.addView(metric("月净支出", TransactionStore.formatMoneySigned(expense), expense < 0 ? Ui.SUCCESS : Ui.WARNING));
        metrics.addView(metric("收入", TransactionStore.formatMoneySigned(income), income >= 0 ? Ui.SUCCESS : Ui.WARNING));
        metrics.addView(metric("结余", TransactionStore.formatMoneySigned(income - expense), Ui.INK));
        summary.addView(metrics);
        if (refundTotal > 0) {
            summary.addView(Ui.spacer(this, 8));
            TextView refundNote = Ui.text(this,
                    "月净支出已扣除退款 ¥" + PaymentParser.formatMoney(refundTotal),
                    12, Ui.MUTED, Typeface.NORMAL);
            refundNote.setGravity(Gravity.CENTER);
            summary.addView(refundNote);
        }
        body.addView(summary);

        LinearLayout trendCard = Ui.card(this);
        renderTrend(trendCard);
        body.addView(trendCard);

        LinearLayout chartCard = Ui.card(this);
        chartCard.addView(Ui.text(this, "净支出分类构成", 16, Ui.INK, Typeface.BOLD));
        chartCard.addView(Ui.spacer(this, 8));
        if (breakdown.groups.isEmpty()) {
            chartCard.addView(Ui.text(this, "本月没有支出或退款", 14, Ui.INK_SUB, Typeface.NORMAL));
        } else {
            String hint = breakdown.positiveCents > 0
                    ? (breakdown.netCents == breakdown.positiveCents ? "点击圆环或分类查看每笔账单"
                    : "圆环只显示净支出为正的分类，净退款列在下方。点击分类查看明细")
                    : "点击分类查看支出和退款明细";
            chartCard.addView(Ui.text(this, hint, 12, Ui.INK_SUB, Typeface.NORMAL));
        }
        if (breakdown.positiveCents > 0) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 190), Ui.dp(this, 190));
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            lp.setMargins(0, Ui.dp(this, 10), 0, Ui.dp(this, 4));
            chartCard.addView(new DonutChartView(breakdown), lp);
        }
        ExpenseBreakdown.Group selected = null;
        int colorIndex = 0;
        for (ExpenseBreakdown.Group group : breakdown.groups) {
            int color = group.netCents > 0 ? CHART_COLORS[breakdown.paletteIndex(colorIndex++, CHART_COLORS.length)] : Ui.MUTED;
            chartCard.addView(categoryRow(group, breakdown.positiveCents, color));
            if (group.name.equals(detailCategory)) selected = group;
        }
        body.addView(chartCard);

        // 从确认或编辑页返回时，重查当前分类。最后一笔移走后不再保留旧列表。
        if (selected != null) {
            showDetails(selected);
        } else if (detailCategory != null) {
            if (detailDialog != null) detailDialog.dismiss();
            detailCategory = null;
            Toast.makeText(this, "该分类本月已无支出或退款", Toast.LENGTH_SHORT).show();
        }

        // 资产快照
        LinearLayout asset = Ui.card(this);
        asset.addView(Ui.text(this, "资产快照", 16, Ui.INK, Typeface.BOLD));
        asset.addView(Ui.spacer(this, 10));
        LinearLayout assetRow = Ui.row(this);
        assetRow.addView(metric("总资产", TransactionStore.formatMoneySigned(assetCents), Ui.ACCENT));
        assetRow.addView(metric("总负债", TransactionStore.formatMoneySigned(liabilityCents), Ui.MUTED));
        asset.addView(assetRow);
        body.addView(asset);
    }

    private void renderTrend(LinearLayout card) {
        card.removeAllViews();
        ExpenseTrend.Series series = new ExpenseTrend.Series(trend, trendCategory, System.currentTimeMillis());
        ExpenseTrend.Month first = trend.months[0], last = trend.selected();
        LinearLayout head = Ui.row(this);
        head.addView(Ui.text(this, "近半年净支出", 16, Ui.INK, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView filter = Ui.chip(this, (trendCategory == null ? "全部分类" : trendCategory) + "  ▾",
                Ui.ACCENT_DARK, Ui.ACCENT_SOFT);
        filter.setMaxWidth(Ui.dp(this, 134));
        filter.setSingleLine();
        filter.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        filter.setOnClickListener(v -> chooseTrendCategory(card));
        head.addView(filter);
        card.addView(head);
        card.addView(Ui.spacer(this, 6));
        String period = first.label() + "至" + (first.year == last.year ? last.number + "月" : last.label());
        card.addView(Ui.text(this, period + " · 元　— 无记录", 12, Ui.INK_SUB, Typeface.NORMAL));
        card.addView(Ui.spacer(this, 6));
        card.addView(new ExpenseTrendChart(this, trend, series, index -> {
            ExpenseTrend.Month month = trend.months[index];
            ExpenseBreakdown.Group value = series.values[index];
            if (month == last) {
                if (trendCategory != null && value != null) showDetails(value);
                return;
            }
            selectedMonth = month.start;
            if (trendCategory != null && value != null) detailCategory = trendCategory;
            render();
        }));
        card.addView(Ui.spacer(this, 6));
        ExpenseBreakdown.Group current = series.values[series.values.length - 1];
        String hint = trendCategory == null ? "点击月份查看当月统计" : "点击有记录的月份查看明细";
        if (series.low < 0) hint += " · 负数为净退款";
        card.addView(Ui.text(this, hint, 12, Ui.INK_SUB, Typeface.NORMAL));
        if (trendCategory != null) {
            String text = last.number + "月" + (current == null ? "暂无记录"
                    : "净支出 " + netAmount(current.netCents) + " · " + current.count + " 笔明细 ›");
            TextView detail = Ui.text(this, text, 13, current == null ? Ui.INK_SUB : Ui.ACCENT_DARK, Typeface.BOLD);
            detail.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 4));
            if (current != null) detail.setOnClickListener(v -> showDetails(current));
            card.addView(detail);
        }
        card.addView(Ui.spacer(this, 8));
        card.addView(Ui.line(this));
        card.addView(Ui.spacer(this, 8));
        if (series.completedCount == 0) {
            card.addView(Ui.text(this, "已结束的月份暂无记录，暂不计算月均", 12, Ui.INK_SUB, Typeface.NORMAL));
            return;
        }
        LinearLayout average = Ui.row(this);
        average.addView(Ui.text(this, "月均 " + netAmount(series.averageCents), 15, Ui.INK, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (BudgetActivity.canPrefill(trendCategory, series.averageCents)) {
            TextView budget = Ui.chip(this, "按月均设预算 ›", Ui.ACCENT_DARK, Ui.ACCENT_SOFT);
            budget.setOnClickListener(v -> startActivity(
                    BudgetActivity.intentForAverage(this, trendCategory, series.averageCents)));
            average.addView(budget);
        }
        card.addView(average);
        card.addView(Ui.spacer(this, 4));
        card.addView(Ui.text(this, "首笔起算，已结束 " + series.completedCount
                + " 个月，空月按 0 计", 12, Ui.INK_SUB, Typeface.NORMAL));
    }

    private void chooseTrendCategory(LinearLayout card) {
        List<String> options = new ArrayList<>(trend.categories);
        if (trendCategory != null && !options.contains(trendCategory)) options.add(trendCategory);
        int checked = trendCategory == null ? 0 : options.indexOf(trendCategory) + 1;
        options.add(0, "全部分类");
        filterDialog = new AlertDialog.Builder(this)
                .setTitle("选择趋势分类")
                .setSingleChoiceItems(options.toArray(new String[0]), checked, (dialog, index) -> {
                    trendCategory = index == 0 ? null : options.get(index);
                    dialog.dismiss();
                    renderTrend(card);
                })
                .setNegativeButton("取消", null)
                .setOnDismissListener(dialog -> filterDialog = null)
                .show();
    }

    private void showDetails(ExpenseBreakdown.Group group) {
        detailCategory = group.name;
        ExpenseTrend.Month month = trend.selected();
        List<Transaction> entries = store.categoryTransactionsBetween(group.name, month.start, month.end);
        ArrayAdapter<Transaction> adapter = new ArrayAdapter<Transaction>(this, 0, entries) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                DetailRow row = convertView instanceof DetailRow ? (DetailRow) convertView : new DetailRow(getContext());
                row.bind(getItem(position));
                return row;
            }
        };
        if (detailDialog == null) {
            detailHeader = Ui.text(this, "", 15, Ui.INK, Typeface.BOLD);
            int pad = Ui.dp(this, 18);
            detailHeader.setPadding(pad, pad, pad, Ui.dp(this, 12));
            detailDialog = new AlertDialog.Builder(this)
                    .setCustomTitle(detailHeader)
                    .setAdapter(adapter, null)
                    .setPositiveButton("关闭", null)
                    .setOnDismissListener(dialog -> {
                        detailCategory = null;
                        detailDialog = null;
                        detailHeader = null;
                    })
                    .show();
            detailDialog.getListView().setOnItemClickListener((parent, view, position, id) -> {
                Transaction tx = (Transaction) parent.getItemAtPosition(position);
                startActivity(tx.confirmStatus == Transaction.CONFIRM_PENDING
                        ? QuickConfirmActivity.intentForTransaction(this, tx.id)
                        : EditTransactionActivity.intentForTransaction(this, tx.id));
            });
        } else {
            ListView list = detailDialog.getListView();
            int first = list.getFirstVisiblePosition();
            int top = list.getChildCount() > 0 ? list.getChildAt(0).getTop() : 0;
            list.setAdapter(adapter);
            list.setSelectionFromTop(Math.min(first, entries.size() - 1), top - list.getListPaddingTop());
        }
        detailHeader.setText(getString(R.string.stats_details, month.label(), group.name, group.count,
                PaymentParser.formatMoney(group.expenseCents()), PaymentParser.formatMoney(group.refundCents),
                netAmount(group.netCents)));
    }

    private static String netAmount(long cents) {
        return (cents < 0 ? "-¥" : "¥") + PaymentParser.formatMoney(Math.abs(cents));
    }

    private static final class DetailRow extends LinearLayout {
        private final TextView title, amount, purpose, meta;

        DetailRow(Context context) {
            super(context);
            setOrientation(VERTICAL);
            int horizontal = Ui.dp(context, 18), vertical = Ui.dp(context, 12);
            setPadding(horizontal, vertical, horizontal, vertical);
            LinearLayout line = Ui.row(context);
            title = Ui.text(context, "", 15, Ui.INK, Typeface.BOLD);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            line.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
            amount = Ui.text(context, "", 14, Ui.INK, Typeface.BOLD);
            amount.setPadding(Ui.dp(context, 6), 0, 0, 0);
            line.addView(amount);
            addView(line);
            purpose = Ui.text(context, "", 13, Ui.INK_SUB, Typeface.NORMAL);
            purpose.setPadding(0, Ui.dp(context, 5), 0, Ui.dp(context, 3));
            addView(purpose);
            meta = Ui.text(context, "", 12, Ui.INK_SUB, Typeface.NORMAL);
            addView(meta);
        }

        void bind(Transaction tx) {
            boolean refund = "refund".equals(tx.type);
            boolean pending = tx.confirmStatus == Transaction.CONFIRM_PENDING;
            String fine = tx.displayTitle();
            String merchant = Purpose.clean(tx.merchant);
            if ("手动".equals(merchant)) merchant = "";
            String note = Purpose.clean(tx.note);
            String label = !note.isEmpty() && !note.equals(Purpose.clean(tx.rawText)) ? note : merchant;
            String source = Purpose.clean(tx.sourceApp);
            if (label.isEmpty() && !"手动".equals(source)) label = source;
            if (label.isEmpty() || label.equals(tx.category)) label = fine;
            title.setText(label);
            amount.setText(getContext().getString(refund ? R.string.stats_refund : R.string.stats_expense,
                    PaymentParser.formatMoney(tx.amountCents)));
            amount.setTextColor(refund ? Ui.SUCCESS : Ui.WARNING);
            String extra = !merchant.isEmpty() && !merchant.equals(label) && !merchant.equals(tx.category)
                    ? " · " + merchant : "";
            String subtitle = label.equals(fine) ? (pending ? "待确认" : "")
                    : getContext().getString(R.string.stats_purpose, pending ? "待确认 · " : "", fine, extra);
            purpose.setText(subtitle);
            purpose.setVisibility(subtitle.isEmpty() ? GONE : VISIBLE);
            meta.setPadding(0, subtitle.isEmpty() ? Ui.dp(getContext(), 5) : 0, 0, 0);
            purpose.setTextColor(pending ? Ui.PENDING_AMBER : Ui.INK_SUB);
            meta.setText(getContext().getString(R.string.stats_account, TransactionStore.formatDateTime(tx.occurredAt),
                    TextUtils.isEmpty(tx.accountName) ? "未指定账户" : tx.accountName));
        }
    }

    private LinearLayout metric(String label, String value, int color) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        TextView caption = Ui.text(this, label, 12, Ui.MUTED, Typeface.NORMAL);
        caption.setGravity(Gravity.CENTER);
        box.addView(caption);
        box.addView(Ui.spacer(this, 4));
        TextView number = Ui.text(this, value, 17, color, Typeface.BOLD);
        number.setGravity(Gravity.CENTER);
        number.setPadding(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
        number.setMaxLines(1);
        number.setAutoSizeTextTypeUniformWithConfiguration(9, 17, 1, TypedValue.COMPLEX_UNIT_SP);
        box.addView(number);
        box.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return box;
    }

    private LinearLayout categoryRow(ExpenseBreakdown.Group group, long positiveCents, int color) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        box.setOnClickListener(v -> showDetails(group));
        Ui.rippleMasked(box);

        LinearLayout row = Ui.row(this);
        TextView icon = Ui.text(this, Ui.categoryEmoji(group.name), 15, Ui.INK, Typeface.NORMAL);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(Ui.bg(this, Ui.categoryPastelBg(group.name), 999));
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32)));

        LinearLayout label = new LinearLayout(this);
        label.setOrientation(LinearLayout.VERTICAL);
        label.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 6), 0);
        TextView name = Ui.text(this, group.name, 15, Ui.INK, Typeface.BOLD);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        label.addView(name);
        label.addView(Ui.spacer(this, 4));
        label.addView(Ui.text(this, group.count + " 笔 · 查看明细 ›", 12, Ui.ACCENT_DARK, Typeface.NORMAL));
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        long value = group.netCents;
        int pct = value > 0 ? (int) Math.round(value * 100.0 / positiveCents) : 0;
        String tag = value < 0 ? "净退款" : value == 0 ? "已抵消" : pct == 0 ? "<1%" : pct + "%";
        LinearLayout amount = new LinearLayout(this);
        amount.setOrientation(LinearLayout.VERTICAL);
        amount.setGravity(Gravity.END);
        amount.addView(Ui.text(this, netAmount(value), 14, value < 0 ? Ui.SUCCESS : Ui.INK, Typeface.BOLD),
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        amount.addView(Ui.spacer(this, 4));
        amount.addView(Ui.text(this, tag, 12, Ui.INK_SUB, Typeface.NORMAL),
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row.addView(amount);
        box.addView(row);

        if (value > 0) {
            box.addView(Ui.spacer(this, 6));
            int fillWeight = Math.max(1, pct);
            LinearLayout bar = Ui.row(this);
            bar.setBackground(Ui.bg(this, Ui.PROGRESS_TRACK, 999));
            View filled = new View(this);
            filled.setBackground(Ui.bg(this, color, 999));
            bar.addView(filled, new LinearLayout.LayoutParams(0, Ui.dp(this, 6), fillWeight));
            bar.addView(new View(this), new LinearLayout.LayoutParams(0, Ui.dp(this, 6), 100 - fillWeight));
            box.addView(bar);
        }
        return box;
    }

    /**
     * 纯原生 Canvas 环形占比图
     */
    private final class DonutChartView extends View {
        private final ExpenseBreakdown breakdown;
        private ExpenseBreakdown.Group touched;
        private float downX, downY;
        private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();

        DonutChartView(ExpenseBreakdown breakdown) {
            super(StatsActivity.this);
            this.breakdown = breakdown;
            Context context = getContext();
            setClickable(true);
            // 分类行提供等价的无障碍入口。
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            arcPaint.setStyle(Paint.Style.STROKE);
            arcPaint.setStrokeCap(Paint.Cap.BUTT);

            labelPaint.setColor(Ui.MUTED);
            labelPaint.setTextAlign(Paint.Align.CENTER);
            labelPaint.setTextSize(Ui.dp(context, 11));

            valuePaint.setColor(Ui.INK);
            valuePaint.setTypeface(Typeface.DEFAULT_BOLD);
            valuePaint.setTextAlign(Paint.Align.CENTER);
            valuePaint.setTextSize(Ui.dp(context, 16));
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            float size = Math.min(w, h);
            arcPaint.setStrokeWidth(size * 0.16f);
            float radius = size * 0.4f;
            oval.set(w / 2f - radius, h / 2f - radius, w / 2f + radius, h / 2f + radius);
        }

        @Override
        public boolean performClick() {
            if (touched == null) return false;
            super.performClick();
            showDetails(touched);
            touched = null;
            return true;
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = event.getX();
                downY = event.getY();
                touched = hit(downX, downY);
                return touched != null;
            }
            if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN
                    || Math.hypot(event.getX() - downX, event.getY() - downY)
                    > android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                touched = null;
            } else if (action == MotionEvent.ACTION_UP) {
                if (touched != null && hit(event.getX(), event.getY()) == touched) return performClick();
                touched = null;
            }
            return true;
        }

        private ExpenseBreakdown.Group hit(float x, float y) {
            return breakdown.sectorAt(x - oval.centerX(), y - oval.centerY(),
                    oval.width() / 2f, arcPaint.getStrokeWidth());
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            long cumulative = 0;
            float start = 0;
            int colorIndex = 0;
            for (ExpenseBreakdown.Group group : breakdown.groups) {
                if (group.netCents <= 0) continue;
                cumulative += group.netCents;
                float end = breakdown.degrees(cumulative);
                arcPaint.setColor(CHART_COLORS[breakdown.paletteIndex(colorIndex++, CHART_COLORS.length)]);
                canvas.drawArc(oval, start - 90f, end - start, false, arcPaint);
                start = end;
            }
            float cx = oval.centerX(), cy = oval.centerY();
            canvas.drawText(breakdown.positiveCents == breakdown.netCents ? "月净支出" : "正净额合计", cx, cy - Ui.dp(getContext(), 6), labelPaint);
            String label = "¥" + PaymentParser.formatMoney(breakdown.positiveCents);
            float maxWidth = oval.width() - arcPaint.getStrokeWidth() - Ui.dp(getContext(), 8);
            valuePaint.setTextSize(Ui.dp(getContext(), 16));
            if (valuePaint.measureText(label) > maxWidth) {
                valuePaint.setTextSize(valuePaint.getTextSize() * maxWidth / valuePaint.measureText(label));
            }
            canvas.drawText(label, cx, cy + Ui.dp(getContext(), 14), valuePaint);
        }
    }
}
