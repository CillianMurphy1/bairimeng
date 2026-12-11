package com.personal.xiaomiledger;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 钱迹风收支统计页：月份切换 + 环形占比图 + 分类支出排行
 */
public class StatsActivity extends Activity {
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
    private Calendar selectedMonth = Calendar.getInstance();
    private LinearLayout body;

    private static final class CategoryStat {
        final String name;
        final long amountCents;
        CategoryStat(String name, long amountCents) {
            this.name = name;
            this.amountCents = amountCents;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        selectedMonth.set(Calendar.DAY_OF_MONTH, 1);
        Ui.applyBackground(this);
        store = new TransactionStore(this);
        buildShell();
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (body != null) {
            render();
        }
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

        String monthLabel = new SimpleDateFormat("yyyy年M月", Locale.CHINA).format(selectedMonth.getTime());
        TextView cur = Ui.text(this, monthLabel, 16, Ui.INK, Typeface.BOLD);
        cur.setGravity(Gravity.CENTER);
        monthBar.addView(cur, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView next = Ui.text(this, "下月 ›", 13, Ui.ACCENT, Typeface.BOLD);
        next.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        next.setOnClickListener(v -> { selectedMonth.add(Calendar.MONTH, 1); render(); });
        monthBar.addView(next);
        body.addView(monthBar);

        long[] range = monthRange();
        long expense = store.netExpenseBetween(range[0], range[1]);
        long refundTotal = store.refundSumBetween(range[0], range[1]);
        long income = store.sumBetween("income", range[0], range[1]);

        // 总览卡片
        LinearLayout summary = Ui.card(this);
        LinearLayout metrics = Ui.row(this);
        metrics.addView(metric("净支出", TransactionStore.formatMoneySigned(expense), Ui.WARNING));
        metrics.addView(metric("收入", TransactionStore.formatMoneySigned(income), income >= 0 ? Ui.SUCCESS : Ui.WARNING));
        metrics.addView(metric("结余", TransactionStore.formatMoneySigned(income - expense), Ui.INK));
        summary.addView(metrics);
        if (refundTotal > 0) {
            summary.addView(Ui.spacer(this, 8));
            TextView refundNote = Ui.text(this,
                    "已按同分类冲减本月退款 ¥" + PaymentParser.formatMoney(refundTotal),
                    12, Ui.MUTED, Typeface.NORMAL);
            refundNote.setGravity(Gravity.CENTER);
            summary.addView(refundNote);
        }
        body.addView(summary);

        // 统计全部分类净支出（已按同分类扣除退款；保留跨月/超额退款后的负净值分类）
        List<CategoryStat> stats = new ArrayList<>();
        List<CategoryStat> netRefundCats = new ArrayList<>();
        long chartTotal = 0L;
        for (Map.Entry<String, Long> entry : store.expenseByCategoryBetween(range[0], range[1]).entrySet()) {
            if (entry.getValue() == null || entry.getValue() == 0L) continue;
            if (entry.getValue() > 0) {
                stats.add(new CategoryStat(entry.getKey(), entry.getValue()));
                chartTotal += entry.getValue();
            } else {
                netRefundCats.add(new CategoryStat(entry.getKey(), entry.getValue()));
            }
        }
        Collections.sort(stats, new Comparator<CategoryStat>() {
            @Override
            public int compare(CategoryStat a, CategoryStat b) {
                return Long.compare(b.amountCents, a.amountCents);
            }
        });
        Collections.sort(netRefundCats, new Comparator<CategoryStat>() {
            @Override
            public int compare(CategoryStat a, CategoryStat b) {
                return Long.compare(a.amountCents, b.amountCents);
            }
        });

        // 环形图表 + 排行卡片
        LinearLayout chartCard = Ui.card(this);
        chartCard.addView(Ui.text(this, "净支出分类构成", 16, Ui.INK, Typeface.BOLD));
        chartCard.addView(Ui.spacer(this, 12));

        if (stats.isEmpty() && netRefundCats.isEmpty()) {
            TextView empty = Ui.text(this, "本月还没有净支出数据", 14, Ui.MUTED, Typeface.NORMAL);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, Ui.dp(this, 28), 0, Ui.dp(this, 24));
            chartCard.addView(empty);
        } else {
            if (!stats.isEmpty()) {
                DonutChartView donut = new DonutChartView(this, stats, chartTotal);
                LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(Ui.dp(this, 190), Ui.dp(this, 190));
                dLp.gravity = Gravity.CENTER_HORIZONTAL;
                chartCard.addView(donut, dLp);
                chartCard.addView(Ui.spacer(this, 14));

                for (int i = 0; i < stats.size(); i++) {
                    CategoryStat st = stats.get(i);
                    int color = CHART_COLORS[i % CHART_COLORS.length];
                    chartCard.addView(categoryRow(st.name, st.amountCents, chartTotal, color));
                }
            }
            if (!netRefundCats.isEmpty()) {
                if (!stats.isEmpty()) {
                    chartCard.addView(Ui.spacer(this, 8));
                    chartCard.addView(Ui.line(this));
                    chartCard.addView(Ui.spacer(this, 8));
                }
                chartCard.addView(Ui.text(this, "退款净冲减分类（本月退款超出该类支出）", 12, Ui.ACCENT_DARK, Typeface.BOLD));
                for (CategoryStat st : netRefundCats) {
                    chartCard.addView(negativeCategoryRow(st.name, st.amountCents));
                }
            }
        }
        body.addView(chartCard);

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

    private long[] monthRange() {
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

    private LinearLayout categoryRow(String name, long value, long total, int barColor) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));

        int pct = total <= 0 ? 0 : (int) Math.round(value * 100.0 / total);

        LinearLayout row = Ui.row(this);
        TextView icon = Ui.text(this, Ui.categoryEmoji(name), 15, Ui.INK, Typeface.NORMAL);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(Ui.bg(this, Ui.categoryPastelBg(name), 999));
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32)));

        TextView nameTv = Ui.text(this, name, 14, Ui.INK, Typeface.BOLD);
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        nLp.setMargins(Ui.dp(this, 10), 0, 0, 0);
        row.addView(nameTv, nLp);

        TextView pctTv = Ui.text(this, pct + "%  ", 12, Ui.MUTED, Typeface.NORMAL);
        row.addView(pctTv);

        TextView amount = Ui.text(this, "¥" + PaymentParser.formatMoney(value), 14, Ui.INK, Typeface.BOLD);
        row.addView(amount);
        box.addView(row);
        box.addView(Ui.spacer(this, 6));

        int fillWeight = Math.max(2, Math.min(100, pct));
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(Ui.bg(this, Ui.PROGRESS_TRACK, 999));
        View filled = new View(this);
        filled.setBackground(Ui.bg(this, barColor, 999));
        bar.addView(filled, new LinearLayout.LayoutParams(0, Ui.dp(this, 6), fillWeight));
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, Ui.dp(this, 6), 100 - fillWeight));
        box.addView(bar);
        return box;
    }

    private LinearLayout negativeCategoryRow(String name, long negativeValue) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
        TextView icon = Ui.text(this, Ui.categoryEmoji(name), 15, Ui.INK, Typeface.NORMAL);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(Ui.bg(this, Ui.categoryPastelBg(name), 999));
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32)));

        TextView nameTv = Ui.text(this, name, 14, Ui.INK, Typeface.BOLD);
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        nLp.setMargins(Ui.dp(this, 10), 0, 0, 0);
        row.addView(nameTv, nLp);

        TextView tagTv = Ui.text(this, "退款冲减  ", 12, Ui.ACCENT_DARK, Typeface.NORMAL);
        row.addView(tagTv);

        TextView amount = Ui.text(this, "-¥" + PaymentParser.formatMoney(Math.abs(negativeValue)),
                14, Ui.SUCCESS, Typeface.BOLD);
        row.addView(amount);
        return row;
    }

    /**
     * 纯原生 Canvas 环形占比图
     */
    private static final class DonutChartView extends View {
        private final List<CategoryStat> stats;
        private final long total;
        private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();

        DonutChartView(Context context, List<CategoryStat> stats, long total) {
            super(context);
            this.stats = stats;
            this.total = total;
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
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            float stroke = Math.min(w, h) * 0.16f;
            arcPaint.setStrokeWidth(stroke);
            float pad = stroke * 0.6f;
            oval.set(pad, pad, w - pad, h - pad);

            float startAngle = -90f;
            float gap = stats.size() > 1 ? 1.2f : 0f;
            for (int i = 0; i < stats.size(); i++) {
                float sweep = total <= 0 ? 0f : (stats.get(i).amountCents * 360f / total);
                float drawSweep = stats.size() == 1 ? 360f : Math.max(0.5f, sweep - Math.min(gap, sweep * 0.4f));
                arcPaint.setColor(CHART_COLORS[i % CHART_COLORS.length]);
                canvas.drawArc(oval, startAngle, drawSweep, false, arcPaint);
                startAngle += sweep;
            }

            float cx = w / 2f;
            float cy = h / 2f;
            canvas.drawText("总支出", cx, cy - Ui.dp(getContext(), 6), labelPaint);
            canvas.drawText("¥" + PaymentParser.formatMoney(total), cx, cy + Ui.dp(getContext(), 14), valuePaint);
        }
    }
}
