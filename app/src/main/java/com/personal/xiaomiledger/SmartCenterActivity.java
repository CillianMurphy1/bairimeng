package com.personal.xiaomiledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 智能中心：本月消费洞察 + 自定义自动分类规则 + 已学习商户习惯 + 通知屏蔽管理。
 */
public class SmartCenterActivity extends Activity {
    private TransactionStore store;
    private LinearLayout root;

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
        if (root != null) render();
    }

    @Override
    protected void onDestroy() {
        if (store != null) store.close();
        super.onDestroy();
    }

    private void buildShell() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Ui.pageBgColor(this));

        TextView addRuleBtn = Ui.text(this, "+ 新规则", 13, Ui.ACCENT, Typeface.BOLD);
        addRuleBtn.setBackground(Ui.bg(this, Ui.ACCENT_SOFT, 999));
        addRuleBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        addRuleBtn.setOnClickListener(v -> showAddRuleDialog());
        page.addView(Ui.topBar(this, "智能中心", addRuleBtn));

        ScrollView scroll = new ScrollView(this);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 30));
        Ui.applyBottomNavInset(root, 30);
        scroll.addView(root);
        page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(page);
    }

    private void render() {
        root.removeAllViews();
        addPendingQueueCard();
        addMonthlyInsightCard();
        addCustomRulesCard();
        addLearnedHabitsCard();
        addBlockedSourcesCard();
    }

    private void addPendingQueueCard() {
        int pending = store.pendingCount();
        if (pending <= 0) return;
        List<Transaction> list = store.pendingTransactions(1);
        if (list.isEmpty()) return;
        Transaction first = list.get(0);

        LinearLayout card = Ui.row(this);
        card.setBackground(Ui.strokeBg(this, Ui.PENDING_BG, 16, Ui.PENDING_BORDER));
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, Ui.dp(this, 10));
        card.setLayoutParams(lp);
        card.setOnClickListener(v -> startActivity(QuickConfirmActivity.intentForQueue(this, first.id)));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(Ui.text(this, "⏳ 有 " + pending + " 笔待确认账单", 15, Ui.PENDING_AMBER, Typeface.BOLD));
        left.addView(Ui.spacer(this, 3));
        left.addView(Ui.text(this, "点击进入连续确认队列，点选用途的同时可勾选自动归类", 12, Ui.INK_SUB, Typeface.NORMAL));
        card.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        card.addView(Ui.chip(this, "连续确认", Color.WHITE, Ui.PENDING_AMBER));
        root.addView(card);
    }

    private void addMonthlyInsightCard() {
        TransactionStore.SpendingInsight insight = store.computeMonthlyInsight(System.currentTimeMillis());
        LinearLayout card = Ui.card(this);

        LinearLayout head = Ui.row(this);
        head.addView(Ui.text(this, "📊 本月消费智能洞察", 16, Ui.INK, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(Ui.chip(this, "第 " + insight.elapsedDays + "/" + insight.totalDaysInMonth + " 天", Ui.ACCENT, Ui.ACCENT_SOFT));
        card.addView(head);
        card.addView(Ui.spacer(this, 12));

        LinearLayout metrics = Ui.row(this);
        metrics.addView(metricBox("本月已花", "¥" + PaymentParser.formatMoney(insight.thisMonthExpenseCents), Ui.WARNING));
        metrics.addView(metricBox("日均支出", "¥" + PaymentParser.formatMoney(insight.dailyAvgCents), Ui.INK));
        metrics.addView(metricBox("预计月底", "¥" + PaymentParser.formatMoney(insight.projectedMonthEndCents), Ui.ACCENT));
        card.addView(metrics);
        card.addView(Ui.spacer(this, 12));

        // 同期对比 + 预算预判
        StringBuilder summary = new StringBuilder();
        if (insight.lastMonthSamePeriodExpenseCents > 0) {
            long diff = insight.thisMonthExpenseCents - insight.lastMonthSamePeriodExpenseCents;
            double pct = Math.abs(diff) * 100.0 / insight.lastMonthSamePeriodExpenseCents;
            summary.append(diff >= 0
                    ? String.format(Locale.CHINA, "• 较上月同期多花 ¥%s（+%.0f%%）", PaymentParser.formatMoney(diff), pct)
                    : String.format(Locale.CHINA, "• 较上月同期节省 ¥%s（-%.0f%%）", PaymentParser.formatMoney(-diff), pct));
        } else {
            summary.append("• 本月累计消费 ").append(insight.txCount).append(" 笔");
        }
        if (insight.budgetCents > 0) {
            summary.append('\n');
            if (insight.projectedMonthEndCents > insight.budgetCents) {
                long over = insight.projectedMonthEndCents - insight.budgetCents;
                summary.append("• 按当前消费节奏，月底预计超出总预算 ¥").append(PaymentParser.formatMoney(over));
            } else {
                long save = insight.budgetCents - insight.projectedMonthEndCents;
                summary.append("• 按当前消费节奏，月底预计结余预算 ¥").append(PaymentParser.formatMoney(save));
            }
        }
        TextView tip = Ui.text(this, summary.toString(), 13, Ui.INK_SUB, Typeface.NORMAL);
        tip.setBackground(Ui.bg(this, Ui.PAPER_LIGHT, 12));
        tip.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        card.addView(tip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (!insight.topCategories.isEmpty()) {
            card.addView(Ui.spacer(this, 10));
            StringBuilder cats = new StringBuilder("热门分类：");
            for (int i = 0; i < insight.topCategories.size(); i++) {
                Map.Entry<String, Long> e = insight.topCategories.get(i);
                if (i > 0) cats.append("  ·  ");
                cats.append(e.getKey()).append(" ¥").append(PaymentParser.formatMoney(e.getValue()));
            }
            card.addView(Ui.text(this, cats.toString(), 12, Ui.MUTED, Typeface.NORMAL));
        }
        if (!insight.topMerchants.isEmpty()) {
            card.addView(Ui.spacer(this, 6));
            StringBuilder ms = new StringBuilder("常去商户：");
            for (int i = 0; i < insight.topMerchants.size(); i++) {
                TransactionStore.MerchantStat st = insight.topMerchants.get(i);
                if (i > 0) ms.append("  ·  ");
                ms.append(st.name).append("(").append(st.count).append("次 ¥")
                        .append(PaymentParser.formatMoney(st.totalCents)).append(")");
            }
            card.addView(Ui.text(this, ms.toString(), 12, Ui.MUTED, Typeface.NORMAL));
        }
        root.addView(card);
    }

    private void addCustomRulesCard() {
        LinearLayout card = Ui.card(this);
        LinearLayout head = Ui.row(this);
        head.addView(Ui.text(this, "⚡ 自定义自动分类规则", 16, Ui.INK, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView add = Ui.text(this, "+ 添加", 13, Ui.ACCENT, Typeface.BOLD);
        add.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        add.setOnClickListener(v -> showAddRuleDialog());
        head.addView(add);
        card.addView(head);
        card.addView(Ui.spacer(this, 4));
        card.addView(Ui.text(this, "命中关键词后自动套用对应分类，勾选免确认后不再弹窗打扰。", 12, Ui.MUTED, Typeface.NORMAL));
        card.addView(Ui.spacer(this, 8));

        List<SmartRuleStore.CustomRule> rules = SmartRuleStore.customRules(this);
        if (rules.isEmpty()) {
            card.addView(Ui.text(this, "暂无自定义规则，例如可添加「楼下小卖部 -> 零食」「房东 -> 住房」。", 13, Ui.MUTED, Typeface.NORMAL));
        } else {
            for (int i = 0; i < rules.size(); i++) {
                if (i > 0) card.addView(Ui.line(this));
                final SmartRuleStore.CustomRule rule = rules.get(i);
                LinearLayout row = Ui.row(this);
                row.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
                LinearLayout info = new LinearLayout(this);
                info.setOrientation(LinearLayout.VERTICAL);
                String typeTag = "income".equals(rule.type) ? "收入"
                        : ("expense".equals(rule.type) ? "支出"
                        : ("refund".equals(rule.type) ? "退款" : "通用"));
                info.addView(Ui.text(this, "「" + rule.keyword + "」→ " + rule.category + " / " + rule.purposeTag, 14, Ui.INK, Typeface.BOLD));
                info.addView(Ui.spacer(this, 2));
                info.addView(Ui.text(this, typeTag + " · " + (rule.autoConfirm ? "高置信免确认入账" : "仅预填分类"), 12, Ui.MUTED, Typeface.NORMAL));
                row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                TextView del = Ui.text(this, "删除", 12, Ui.WARNING, Typeface.BOLD);
                del.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
                del.setOnClickListener(v -> {
                    SmartRuleStore.deleteCustomRule(this, rule.keyword, rule.type);
                    Toast.makeText(this, "已删除规则", Toast.LENGTH_SHORT).show();
                    render();
                });
                row.addView(del);
                card.addView(row);
            }
        }
        root.addView(card);
    }

    private void addLearnedHabitsCard() {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.text(this, "🧠 已学习的商户习惯", 16, Ui.INK, Typeface.BOLD));
        card.addView(Ui.spacer(this, 4));
        card.addView(Ui.text(this, "同一商户确认 2 次且一致率达标后，系统会自动免确认归类。点选可删除学错的习惯。", 12, Ui.MUTED, Typeface.NORMAL));
        card.addView(Ui.spacer(this, 8));

        List<TransactionStore.SmartHabit> habits = store.queryAllSmartHabits();
        if (habits.isEmpty()) {
            card.addView(Ui.text(this, "还没有已学习的商户习惯，日常确认几次账单后会自动沉淀在这里。", 13, Ui.MUTED, Typeface.NORMAL));
        } else {
            int limit = Math.min(30, habits.size());
            for (int i = 0; i < limit; i++) {
                if (i > 0) card.addView(Ui.line(this));
                final TransactionStore.SmartHabit h = habits.get(i);
                LinearLayout row = Ui.row(this);
                row.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
                LinearLayout info = new LinearLayout(this);
                info.setOrientation(LinearLayout.VERTICAL);
                String direction = "income".equals(h.type) ? "收入" : "expense".equals(h.type) ? "支出" : "历史记录";
                info.addView(Ui.text(this, h.merchantKey + "  →  " + new Purpose(h.category, h.purposeTag).label(),
                        14, Ui.INK, Typeface.BOLD));
                info.addView(Ui.spacer(this, 2));
                info.addView(Ui.text(this, direction + " · 已命中 " + h.hitCount + " 次 · " + timeSlotName(h.timeSlot), 12, Ui.MUTED, Typeface.NORMAL));
                row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                TextView del = Ui.text(this, "清除", 12, Ui.MUTED, Typeface.BOLD);
                del.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
                del.setOnClickListener(v -> {
                    store.deleteSmartHabit(h.id);
                    Toast.makeText(this, "已清除该条习惯", Toast.LENGTH_SHORT).show();
                    render();
                });
                row.addView(del);
                card.addView(row);
            }
        }
        root.addView(card);
    }

    private void addBlockedSourcesCard() {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.text(this, "🛡️ 通知屏蔽与误报防护", 16, Ui.INK, Typeface.BOLD));
        card.addView(Ui.spacer(this, 4));
        card.addView(Ui.text(this, "系统热点、互联互通、下载、充电等系统常驻通知已默认全局拦截。如有第三方应用误报，可在「自动记账日志」中点击该条目一键屏蔽。", 12, Ui.MUTED, Typeface.NORMAL));
        card.addView(Ui.spacer(this, 8));

        List<String> blocked = SmartRuleStore.blockedSources(this);
        if (blocked.isEmpty()) {
            card.addView(Ui.text(this, "当前没有手动屏蔽的应用来源。", 13, Ui.MUTED, Typeface.NORMAL));
        } else {
            for (int i = 0; i < blocked.size(); i++) {
                if (i > 0) card.addView(Ui.line(this));
                final String src = blocked.get(i);
                LinearLayout row = Ui.row(this);
                row.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
                row.addView(Ui.text(this, src, 14, Ui.INK, Typeface.BOLD),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                TextView restore = Ui.text(this, "解除屏蔽", 12, Ui.ACCENT, Typeface.BOLD);
                restore.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
                restore.setOnClickListener(v -> {
                    SmartRuleStore.unblockSource(this, src);
                    Toast.makeText(this, "已恢复识别「" + src + "」", Toast.LENGTH_SHORT).show();
                    render();
                });
                row.addView(restore);
                card.addView(row);
            }
        }
        root.addView(card);
    }

    private void showAddRuleDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 12), Ui.dp(this, 20), Ui.dp(this, 4));

        EditText kwInput = new EditText(this);
        kwInput.setHint("商户或通知关键词（如：楼下超市 / 房东 / 食堂）");
        kwInput.setSingleLine(true);
        box.addView(kwInput);
        box.addView(Ui.spacer(this, 8));

        Spinner typeSpinner = new Spinner(this);
        ArrayAdapter<String> typeAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                new String[]{"支出", "收入"});
        typeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        typeSpinner.setAdapter(typeAdapter);
        box.addView(typeSpinner);
        box.addView(Ui.spacer(this, 8));

        Spinner catSpinner = new Spinner(this);
        Runnable refreshCats = () -> {
            String t = typeSpinner.getSelectedItemPosition() == 1 ? "income" : "expense";
            List<String> cats = new ArrayList<>(store.categoryNames(t));
            if (cats.isEmpty()) cats.add("其它");
            ArrayAdapter<String> ca = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, cats);
            ca.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            catSpinner.setAdapter(ca);
        };
        refreshCats.run();
        typeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                refreshCats.run();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        box.addView(catSpinner);
        box.addView(Ui.spacer(this, 8));

        EditText tagInput = new EditText(this);
        tagInput.setHint("显示标签（可选，默认同分类名）");
        tagInput.setSingleLine(true);
        box.addView(tagInput);
        box.addView(Ui.spacer(this, 6));

        CheckBox autoCheck = new CheckBox(this);
        autoCheck.setText("命中后直接自动确认入账（不再弹窗）");
        autoCheck.setChecked(true);
        box.addView(autoCheck);

        new AlertDialog.Builder(this)
                .setTitle("添加自动分类规则")
                .setView(box)
                .setPositiveButton("保存", (dialog, which) -> {
                    String kw = kwInput.getText().toString().trim();
                    if (kw.isEmpty()) {
                        Toast.makeText(this, "请输入关键词", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String type = typeSpinner.getSelectedItemPosition() == 1 ? "income" : "expense";
                    String cat = catSpinner.getSelectedItem() == null ? "其它" : String.valueOf(catSpinner.getSelectedItem());
                    String tag = tagInput.getText().toString().trim();
                    SmartRuleStore.saveCustomRule(this, new SmartRuleStore.CustomRule(
                            kw, type, cat, tag.isEmpty() ? cat : tag, autoCheck.isChecked()));
                    Toast.makeText(this, "规则已保存", Toast.LENGTH_SHORT).show();
                    render();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private LinearLayout metricBox(String label, String value, int color) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.addView(Ui.text(this, label, 12, Ui.MUTED, Typeface.NORMAL));
        box.addView(Ui.spacer(this, 4));
        box.addView(Ui.text(this, value, 16, color, Typeface.BOLD));
        box.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return box;
    }

    private static String timeSlotName(int slot) {
        switch (slot) {
            case 0: return "早餐时段";
            case 1: return "午间时段";
            case 2: return "下午时段";
            case 3: return "晚间时段";
            default: return "夜间时段";
        }
    }
}
