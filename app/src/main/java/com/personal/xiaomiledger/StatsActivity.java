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
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * 钱迹风收支统计页：月份切换 + 环形占比图 + 分类支出排行
 */
public class StatsActivity extends Activity {
    private static final String MONTH = "stats_month";
    private static final String CATEGORY = "stats_category";
    private static final int[] CHART_COLORS = {
            Color.rgb(42, 123, 246),  // Qianji Blue
            Color.rgb(16, 185, 129),  // Emerald
            Color.rgb(245, 158, 11),  // Amber
            Color.rgb(239, 68, 68),   // Coral Red
            Color.rgb(139, 92, 246),  // Violet
            Color.rgb(14, 165, 233),  // Sky
            Color.rgb(236, 72, 153),  // Pink
            Color.rgb(100, 116, 139)  // Slate
    };

    private TransactionStore store;
    private final Calendar selectedMonth = Calendar.getInstance();
    private LinearLayout body;
    private String detailCategory;
    private AlertDialog detailDialog;
    private TextView detailHeader;

    static Intent intentForMonth(Context context, long millis) {
        return new Intent(context, StatsActivity.class).putExtra(MONTH, millis);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        long millis = getIntent().getLongExtra(MONTH, System.currentTimeMillis());
        if (savedInstanceState != null) {
            millis = savedInstanceState.getLong(MONTH, millis);
            detailCategory = savedInstanceState.getString(CATEGORY);
        }
        selectedMonth.setTimeInMillis(millis);
        selectedMonth.set(Calendar.DAY_OF_MONTH, 1);
        Ui.applyBackground(this);
        store = new TransactionStore(this);
        buildShell();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putLong(MONTH, selectedMonth.getTimeInMillis());
        outState.putString(CATEGORY, detailCategory);
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    @Override
    protected void onDestroy() {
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
        prev.setOnClickListener(v -> { selectedMonth.add(Calendar.MONTH, -1); render(); });
        monthBar.addView(prev);

        TextView cur = Ui.text(this, monthLabel(), 16, Ui.INK, Typeface.BOLD);
        cur.setGravity(Gravity.CENTER);
        monthBar.addView(cur, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView next = Ui.text(this, "下月 ›", 13, Ui.ACCENT, Typeface.BOLD);
        next.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        next.setOnClickListener(v -> { selectedMonth.add(Calendar.MONTH, 1); render(); });
        monthBar.addView(next);
        body.addView(monthBar);

        long[] range = TransactionStore.monthRange(selectedMonth.getTimeInMillis());
        ExpenseBreakdown breakdown = store.expenseBreakdownBetween(range[0], range[1]);
        long expense = breakdown.netCents;
        long refundTotal = breakdown.refundCents;
        long income = store.sumBetween("income", range[0], range[1]);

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
            int color = group.netCents > 0 ? CHART_COLORS[colorIndex++ % CHART_COLORS.length] : Ui.MUTED;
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
        assetRow.addView(metric("总资产", TransactionStore.formatMoneySigned(store.totalByKind("asset")), Ui.ACCENT));
        assetRow.addView(metric("总负债", TransactionStore.formatMoneySigned(store.totalByKind("liability")), Ui.MUTED));
        asset.addView(assetRow);
        body.addView(asset);
    }

    private void showDetails(ExpenseBreakdown.Group group) {
        detailCategory = group.name;
        long[] range = TransactionStore.monthRange(selectedMonth.getTimeInMillis());
        List<Transaction> entries = store.categoryTransactionsBetween(group.name, range[0], range[1]);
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
        detailHeader.setText(getString(R.string.stats_details, monthLabel(), group.name, group.count,
                PaymentParser.formatMoney(group.expenseCents()), PaymentParser.formatMoney(group.refundCents),
                netAmount(group.netCents)));
    }

    private static String netAmount(long cents) {
        return (cents < 0 ? "-¥" : "¥") + PaymentParser.formatMoney(Math.abs(cents));
    }

    private String monthLabel() {
        return new SimpleDateFormat("yyyy年M月", Locale.CHINA).format(selectedMonth.getTime());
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
            String label = !TextUtils.isEmpty(tx.note) && !tx.note.equals(tx.rawText) ? tx.note : tx.merchant;
            if (TextUtils.isEmpty(label)) label = tx.sourceApp;
            title.setText(TextUtils.isEmpty(label) ? (refund ? "退款" : "支出") : label);
            amount.setText(getContext().getString(refund ? R.string.stats_refund : R.string.stats_expense,
                    PaymentParser.formatMoney(tx.amountCents)));
            amount.setTextColor(refund ? Ui.SUCCESS : Ui.WARNING);
            String merchant = !TextUtils.isEmpty(tx.merchant) && !tx.merchant.equals(label)
                    && !tx.merchant.equals(tx.category) ? " · " + tx.merchant : "";
            purpose.setText(getContext().getString(R.string.stats_purpose, pending ? "待确认 · " : "",
                    tx.displayTitle(), merchant));
            purpose.setTextColor(pending ? Ui.PENDING_AMBER : Ui.INK_SUB);
            meta.setText(getContext().getString(R.string.stats_account, TransactionStore.formatDateTime(tx.occurredAt),
                    TextUtils.isEmpty(tx.accountName) ? "未指定账户" : tx.accountName));
        }
    }

    private LinearLayout metric(String label, String value, int color) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.addView(Ui.text(this, label, 12, Ui.MUTED, Typeface.NORMAL));
        box.addView(Ui.spacer(this, 4));
        box.addView(Ui.text(this, value, 17, color, Typeface.BOLD));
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
        label.addView(Ui.text(this, group.name, 15, Ui.INK, Typeface.BOLD));
        label.addView(Ui.spacer(this, 4));
        label.addView(Ui.text(this, group.count + " 笔 · 查看明细 ›", 12, Ui.ACCENT_DARK, Typeface.NORMAL));
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        long value = group.netCents;
        int pct = value > 0 ? (int) Math.round(value * 100.0 / positiveCents) : 0;
        String tag = value < 0 ? "净退款" : value == 0 ? "已抵消" : pct == 0 ? "<1%" : pct + "%";
        row.addView(Ui.text(this, tag + "  ", 12, Ui.INK_SUB, Typeface.NORMAL));
        row.addView(Ui.text(this, netAmount(value), 14, value < 0 ? Ui.SUCCESS : Ui.INK, Typeface.BOLD));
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
                arcPaint.setColor(CHART_COLORS[colorIndex++ % CHART_COLORS.length]);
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
