package com.personal.xiaomiledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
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
    private static final String TOTAL = "总预算";
    private static final String CATEGORY = "budget_category";
    private static final String AVERAGE = "average_cents";
    private static final String AMOUNT = "draft_amount";
    private static final String SHOW_HINT = "show_average_hint";
    private TransactionStore store;
    private LinearLayout summary, list;
    private Spinner categorySpinner;
    private EditText amountInput;
    private TextView prefillHint;

    static boolean canPrefill(String category, long cents) {
        // 总预算是存储层保留值，不能将同名历史分类误映射为全局预算。
        return !TOTAL.equals(category) && cents > 0
                && TransactionStore.parseYuanToCents(PaymentParser.formatMoney(cents)) != null;
    }

    static Intent intentForAverage(Context context, String category, long cents) {
        return new Intent(context, BudgetActivity.class).putExtra(CATEGORY, category).putExtra(AVERAGE, cents);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applyBackground(this);
        store = new TransactionStore(this);
        buildShell(savedInstanceState);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putString(CATEGORY, (String) categorySpinner.getSelectedItem());
        outState.putString(AMOUNT, amountInput.getText().toString());
        outState.putBoolean(SHOW_HINT, prefillHint.getVisibility() == View.VISIBLE);
        super.onSaveInstanceState(outState);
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

    private void buildShell(Bundle savedState) {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Ui.pageBgColor(this));
        page.addView(Ui.topBar(this, "预算管理", null));

        ScrollView scroll = new ScrollView(this);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 28));
        Ui.applyBottomNavInset(root, 28);
        summary = Ui.card(this);
        list = Ui.card(this);
        root.addView(summary);
        root.addView(budgetForm(savedState));
        root.addView(list);
        scroll.addView(root);
        page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(page);
    }

    private void render() {
        // 只刷新已保存的预算和进度，不重建正在输入的表单。
        summary.removeAllViews();
        list.removeAllViews();
        long now = System.currentTimeMillis();
        TransactionStore.BudgetProgress bp = store.currentMonthBudgetProgress(TOTAL, now);

        // 本月总预算概览卡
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
            summary.addView(Ui.spacer(this, 12));
            summary.addView(progressBar(bp, 7));
            summary.addView(Ui.spacer(this, 6));
            summary.addView(Ui.text(this, "本月剩余 " + bp.daysLeft + " 天 · 剩余额度 ¥" + PaymentParser.formatMoney(Math.max(0, bp.remainingCents)),
                    12, Ui.MUTED, Typeface.NORMAL));
        }
        renderBudgets(now, bp);
    }

    private LinearLayout budgetForm(Bundle savedState) {
        long average = getIntent().getLongExtra(AVERAGE, 0);
        String category = getIntent().getStringExtra(CATEGORY);
        boolean prefill = canPrefill(category, average);
        String amount = prefill ? PaymentParser.formatMoney(average) : "";
        if (savedState != null) {
            category = savedState.getString(CATEGORY);
            amount = savedState.getString(AMOUNT, "");
            prefill = savedState.getBoolean(SHOW_HINT);
        }
        LinearLayout form = Ui.card(this);
        form.addView(Ui.text(this, "设置或调整预算", 16, Ui.INK, Typeface.BOLD));
        form.addView(Ui.spacer(this, 8));
        prefillHint = Ui.text(this, "已按月均预填，可修改。点击保存后更新本月预算", 13, Ui.ACCENT_DARK, Typeface.NORMAL);
        prefillHint.setVisibility(prefill ? View.VISIBLE : View.GONE);
        form.addView(prefillHint);

        categorySpinner = new Spinner(this);
        List<String> options = budgetCategories();
        // 历史账单的分类可能已经不在当前目录中，只在此表单中保留它。
        if (category != null && !category.isEmpty() && !options.contains(category)) options.add(category);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, options);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        categorySpinner.setAdapter(adapter);
        categorySpinner.setSelection(Math.max(0, options.indexOf(category)));
        categorySpinner.setBackground(Ui.strokeBg(this, Ui.PAPER_LIGHT, 12, Ui.BORDER));
        categorySpinner.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        form.addView(label("预算范围"));
        form.addView(categorySpinner);

        amountInput = new EditText(this);
        amountInput.setHint("输入月度预算金额，例如 1500");
        amountInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        amountInput.setText(amount);
        amountInput.setSelection(amountInput.length());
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
        return form;
    }

    private void renderBudgets(long now, TransactionStore.BudgetProgress total) {
        list.addView(Ui.text(this, "本月预算明细（跨月自动延续）", 16, Ui.INK, Typeface.BOLD));
        list.addView(Ui.spacer(this, 8));
        List<Budget> activeBudgets = store.activeMonthlyBudgets(now);
        if (activeBudgets.isEmpty()) {
            TextView empty = Ui.text(this, "还没有设置预算，推荐先设置一个「总预算」", 13, Ui.MUTED, Typeface.NORMAL);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, Ui.dp(this, 24), 0, Ui.dp(this, 20));
            list.addView(empty);
        } else {
            for (int i = 0; i < activeBudgets.size(); i++) {
                if (i > 0) list.addView(Ui.line(this));
                Budget budget = activeBudgets.get(i);
                list.addView(budgetRow(budget, TOTAL.equals(budget.category)
                        ? total : store.currentMonthBudgetProgress(budget.category, now)));
            }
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
        TextView number = Ui.text(this, value, 16, color, Typeface.BOLD);
        number.setGravity(Gravity.CENTER);
        number.setPadding(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
        number.setMaxLines(1);
        number.setAutoSizeTextTypeUniformWithConfiguration(9, 16, 1, TypedValue.COMPLEX_UNIT_SP);
        box.addView(number);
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

    private LinearLayout budgetRow(final Budget budget, TransactionStore.BudgetProgress bp) {
        long spent = bp.spentCents;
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
        box.addView(amount);
        box.addView(Ui.spacer(this, 6));
        box.addView(progressBar(bp, 6));
        return box;
    }

    private LinearLayout progressBar(TransactionStore.BudgetProgress bp, int height) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(Ui.bg(this, Ui.PROGRESS_TRACK, 999));
        bar.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, height)));
        bar.setWeightSum(100);
        if (bp.percent > 0) {
            View filled = new View(this);
            int color = bp.overBudget ? Ui.WARNING : bp.percent >= bp.alertThreshold ? Ui.PENDING_AMBER : Ui.ACCENT;
            filled.setBackground(Ui.bg(this, color, 999));
            bar.addView(filled, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.min(100, bp.percent)));
        }
        return bar;
    }

    private List<String> budgetCategories() {
        ArrayList<String> values = new ArrayList<>();
        values.add(TOTAL);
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
        prefillHint.setVisibility(View.GONE);
        amountInput.getText().clear();
        categorySpinner.setSelection(0);
        Toast.makeText(this, "已保存预算", Toast.LENGTH_SHORT).show();
        render();
    }

    private Long parseAmount(String value) {
        return TransactionStore.parseYuanToCents(value);
    }
}
