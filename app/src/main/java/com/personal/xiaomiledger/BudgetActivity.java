package com.personal.xiaomiledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/**
 * 钱迹风预算管理页：总预算进度 + 日均可花额度 + 80% 预警
 */
public class BudgetActivity extends Activity {
    private TransactionStore store;
    private LinearLayout root;
    private Spinner categorySpinner;
    private EditText amountInput;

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
        if (root != null) {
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
        page.addView(Ui.topBar(this, "预算管理", null));

        ScrollView scroll = new ScrollView(this);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 28));
        Ui.applyBottomNavInset(root, 28);
        scroll.addView(root);
        page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(page);
    }

    private void render() {
        root.removeAllViews();

        TransactionStore.BudgetProgress bp = store.currentMonthBudgetProgress("总预算", System.currentTimeMillis());

        // 本月总预算概览卡
        LinearLayout summary = Ui.card(this);
        LinearLayout head = Ui.row(this);
        head.addView(Ui.text(this, "本月总预算", 16, Ui.INK, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (bp.budgetCents > 0) {
            int warnThreshold = bp.alertThreshold > 0 ? bp.alertThreshold : 80;
            String badgeText = bp.overBudget ? "已超支" : (bp.percent >= warnThreshold ? "已用 " + bp.percent + "% · 注意控制" : "健康 · 已用 " + bp.percent + "%");
            int badgeColor = bp.overBudget ? Ui.WARNING : (bp.percent >= warnThreshold ? Ui.PENDING_AMBER : Ui.SUCCESS);
            int badgeBg = bp.overBudget ? Ui.EXPENSE_BG : (bp.percent >= warnThreshold ? Ui.PENDING_BG : Ui.INCOME_BG);
            head.addView(Ui.chip(this, badgeText, badgeColor, badgeBg));
        }
        summary.addView(head);
        summary.addView(Ui.spacer(this, 14));

        LinearLayout metrics = Ui.row(this);
        metrics.addView(metric("总预算", bp.budgetCents > 0 ? PaymentParser.formatMoney(bp.budgetCents) : "未设置", Ui.INK));
        metrics.addView(metric("净支出", PaymentParser.formatMoney(bp.spentCents), Ui.WARNING));
        metrics.addView(metric("日均可花", bp.budgetCents > 0 ? PaymentParser.formatMoney(bp.dailyAllowanceCents) : "--", Ui.ACCENT));
        summary.addView(metrics);

        if (bp.budgetCents > 0) {
            int warnThreshold = bp.alertThreshold > 0 ? bp.alertThreshold : 80;
            summary.addView(Ui.spacer(this, 12));
            LinearLayout bar = new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setBackground(Ui.bg(this, Ui.PROGRESS_TRACK, 999));
            int pct = Math.max(2, Math.min(100, bp.percent));
            View filled = new View(this);
            filled.setBackground(Ui.bg(this, bp.overBudget ? Ui.WARNING : (bp.percent >= warnThreshold ? Ui.PENDING_AMBER : Ui.ACCENT), 999));
            bar.addView(filled, new LinearLayout.LayoutParams(0, Ui.dp(this, 7), pct));
            bar.addView(new View(this), new LinearLayout.LayoutParams(0, Ui.dp(this, 7), 100 - pct));
            summary.addView(bar);
            summary.addView(Ui.spacer(this, 6));
            summary.addView(Ui.text(this, "本月剩余 " + bp.daysLeft + " 天 · 剩余额度 ¥" + PaymentParser.formatMoney(Math.max(0, bp.remainingCents)),
                    12, Ui.MUTED, Typeface.NORMAL));
        }
        root.addView(summary);

        // 添加/更新预算卡片
        LinearLayout form = Ui.card(this);
        form.addView(Ui.text(this, "设置或调整预算", 16, Ui.INK, Typeface.BOLD));
        form.addView(Ui.spacer(this, 8));

        categorySpinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, budgetCategories());
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        categorySpinner.setAdapter(adapter);
        categorySpinner.setBackground(Ui.strokeBg(this, Ui.PAPER_LIGHT, 12, Ui.BORDER));
        categorySpinner.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        form.addView(label("预算范围"));
        form.addView(categorySpinner);

        amountInput = new EditText(this);
        amountInput.setHint("输入月度预算金额，例如 1500");
        amountInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        amountInput.setTextColor(Ui.INK);
        amountInput.setHintTextColor(Ui.MUTED);
        amountInput.setBackground(Ui.strokeBg(this, Ui.PAPER_LIGHT, 12, Ui.BORDER));
        amountInput.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        amountInput.setMinHeight(Ui.dp(this, 46));
        form.addView(label("预算金额 (元)"));
        form.addView(amountInput);
        form.addView(Ui.spacer(this, 14));

        Button save = new Button(this);
        save.setText("保存预算");
        save.setTextColor(Color.WHITE);
        save.setAllCaps(false);
        save.setBackground(Ui.bg(this, Ui.ACCENT, 12));
        save.setOnClickListener(v -> saveBudget());
        form.addView(save, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46)));
        root.addView(form);

        // 预算明细卡片（自动沿用跨月有效月度预算，支持一键删除）
        LinearLayout list = Ui.card(this);
        list.addView(Ui.text(this, "本月预算明细（跨月自动延续）", 16, Ui.INK, Typeface.BOLD));
        list.addView(Ui.spacer(this, 8));
        long now = System.currentTimeMillis();
        List<Budget> activeBudgets = store.activeMonthlyBudgets(now);
        if (activeBudgets.isEmpty()) {
            TextView empty = Ui.text(this, "还没有设置预算，推荐先设置一个「总预算」", 13, Ui.MUTED, Typeface.NORMAL);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, Ui.dp(this, 24), 0, Ui.dp(this, 20));
            list.addView(empty);
        } else {
            for (int i = 0; i < activeBudgets.size(); i++) {
                if (i > 0) list.addView(Ui.line(this));
                list.addView(budgetRow(activeBudgets.get(i), now));
            }
        }
        root.addView(list);
    }

    private LinearLayout metric(String label, String value, int color) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.addView(Ui.text(this, label, 12, Ui.MUTED, Typeface.NORMAL));
        box.addView(Ui.spacer(this, 4));
        box.addView(Ui.text(this, value, 16, color, Typeface.BOLD));
        box.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return box;
    }

    private TextView label(String text) {
        TextView label = Ui.text(this, text, 12, Ui.INK_SUB, Typeface.BOLD);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Ui.dp(this, 10), 0, Ui.dp(this, 4));
        label.setLayoutParams(params);
        return label;
    }

    private LinearLayout budgetRow(final Budget budget, long now) {
        TransactionStore.BudgetProgress bp = store.currentMonthBudgetProgress(budget.category, now);
        long spent = bp.spentCents;
        int percent = Math.min(100, Math.max(0, bp.percent));
        int warnThreshold = bp.alertThreshold > 0 ? bp.alertThreshold : 80;
        boolean over = bp.overBudget;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));

        LinearLayout row = Ui.row(this);
        row.addView(Ui.text(this, Ui.categoryEmoji(budget.category) + " " + budget.category, 14, Ui.INK, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView amount = Ui.text(this,
                PaymentParser.formatMoney(spent) + " / " + PaymentParser.formatMoney(budget.amountCents) + " (" + bp.percent + "%)",
                13, over ? Ui.WARNING : Ui.INK_SUB, Typeface.BOLD);
        row.addView(amount);

        TextView delBtn = Ui.text(this, "删除", 12, Ui.WARNING, Typeface.BOLD);
        delBtn.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), 0, Ui.dp(this, 4));
        delBtn.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("删除预算")
                .setMessage("确认删除「" + budget.category + "」的月度预算吗？")
                .setPositiveButton("删除", (d, w) -> {
                    store.deleteMonthlyBudget(budget.category);
                    Toast.makeText(this, "已删除预算", Toast.LENGTH_SHORT).show();
                    render();
                })
                .setNegativeButton("取消", null)
                .show());
        row.addView(delBtn);
        box.addView(row);
        box.addView(Ui.spacer(this, 6));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(Ui.bg(this, Ui.PROGRESS_TRACK, 999));
        int fill = Math.max(2, percent);
        View filled = new View(this);
        filled.setBackground(Ui.bg(this, over ? Ui.WARNING : (bp.percent >= warnThreshold ? Ui.PENDING_AMBER : Ui.ACCENT), 999));
        bar.addView(filled, new LinearLayout.LayoutParams(0, Ui.dp(this, 6), fill));
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, Ui.dp(this, 6), 100 - fill));
        box.addView(bar);
        return box;
    }

    private List<String> budgetCategories() {
        ArrayList<String> values = new ArrayList<>();
        values.add("总预算");
        values.addAll(store.categoryNames("expense"));
        return values;
    }

    private void saveBudget() {
        if (categorySpinner.getSelectedItem() == null) {
            Toast.makeText(this, "请选择预算范围", Toast.LENGTH_SHORT).show();
            return;
        }
        Long cents = parseAmount(amountInput.getText().toString());
        if (cents == null || cents <= 0) {
            Toast.makeText(this, "请输入正确预算金额（最多两位小数）", Toast.LENGTH_SHORT).show();
            return;
        }
        store.saveMonthlyBudget(String.valueOf(categorySpinner.getSelectedItem()), cents);
        Toast.makeText(this, "已保存预算", Toast.LENGTH_SHORT).show();
        render();
    }

    private Long parseAmount(String value) {
        return TransactionStore.parseYuanToCents(value);
    }
}
