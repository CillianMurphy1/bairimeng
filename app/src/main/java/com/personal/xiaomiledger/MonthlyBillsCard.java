package com.personal.xiaomiledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class MonthlyBillsCard {
    private static final int POSSIBLE = 0, TRACK = 1, IGNORE = 2;
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA);
    private final Activity activity;
    private final SharedPreferences choices;
    private final Runnable refresh;
    private boolean expanded;

    MonthlyBillsCard(Activity activity, Runnable refresh) {
        this.activity = activity;
        this.refresh = refresh;
        choices = activity.getSharedPreferences("monthly_bill_choices", Context.MODE_PRIVATE);
    }

    private int state(MonthlyBills.Match item) {
        return choices.getInt(item.key, POSSIBLE);
    }

    private void choose(MonthlyBills.Match item, int value) {
        SharedPreferences.Editor edit = choices.edit();
        if (value == POSSIBLE) edit.remove(item.key);
        else edit.putInt(item.key, value);
        edit.apply();
        refresh.run();
    }

    MonthlyBills.Summary load(TransactionStore store, long now) {
        MonthlyBills.Summary summary = new MonthlyBills.Summary();
        for (MonthlyBills.Match item : MonthlyBills.load(store, now)) {
            int choice = state(item);
            if (choice == IGNORE) summary.hidden.add(item);
            else summary.add(item, choice == TRACK);
        }
        return summary;
    }

    LinearLayout build(MonthlyBills.Summary summary, long now) {
        List<MonthlyBills.Match> visible = summary.visible;
        List<MonthlyBills.Match> hidden = summary.hidden;
        LinearLayout card = Ui.card(activity);
        LinearLayout head = Ui.row(activity);
        head.addView(Ui.text(activity, "按月扣费", 16, Ui.INK, Typeface.BOLD), fill());
        head.addView(Ui.chip(activity, "本地识别 · 不记账", Ui.ACCENT_DARK, Ui.ACCENT_SOFT));
        card.addView(head);
        card.addView(Ui.spacer(activity, 8));
        if (summary.tracked > 0) {
            card.addView(Ui.text(activity, "已确认 " + summary.tracked + " 项   ·   本月已扣 ¥" + PaymentParser.formatMoney(summary.paid)
                    + "\n本月预计待扣 ¥" + PaymentParser.formatMoney(summary.upcoming), 14, Ui.INK, Typeface.BOLD));
            card.addView(Ui.spacer(activity, 6));
        }
        String note = visible.isEmpty() ? "暂无待核对的月付。连续 3 个月向同一商户每月支付一笔相近金额后，这里会提示你。"
                : "点商户核对原账单。确认后，每月仅按一次扣费预估，实际支出仍以账单为准。";
        card.addView(Ui.text(activity, note, 12, Ui.INK_SUB, Typeface.NORMAL));

        LocalDate today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate();
        for (int i = 0; i < visible.size() && (i < 4 || expanded); i++) {
            MonthlyBills.Match item = visible.get(i);
            boolean confirmed = state(item) == TRACK;
            LinearLayout row = Ui.row(activity);
            int pad = Ui.dp(activity, 12);
            row.setPadding(0, pad, 0, pad);
            LinearLayout text = new LinearLayout(activity);
            text.setOrientation(LinearLayout.VERTICAL);
            text.addView(Ui.text(activity, item.merchant, 15, Ui.INK, Typeface.BOLD));
            text.addView(Ui.spacer(activity, 3));
            String when = item.next.format(SHORT_DATE);
            String due = item.paidThisMonth ? "本月已扣 · 下次约 " + when
                    : item.next.isBefore(today) ? when + " 左右 · 尚未查到扣费" : "预计 " + when + " 扣费";
            text.addView(Ui.text(activity, (confirmed ? "已确认" : "疑似") + " · " + due,
                    12, confirmed ? Ui.ACCENT_DARK : Ui.INK_SUB, Typeface.NORMAL));
            row.addView(text, fill());
            row.addView(Ui.text(activity, "约 ¥" + PaymentParser.formatMoney(item.amount) + "  ›", 14, Ui.INK, Typeface.BOLD));
            Ui.rippleMasked(row);
            row.setOnClickListener(v -> review(item));
            card.addView(Ui.line(activity));
            card.addView(row);
        }
        if (visible.size() > 4) {
            card.addView(link(expanded ? "收起" : "展开全部 " + visible.size() + " 项", () -> {
                expanded = !expanded;
                refresh.run();
            }));
        }
        if (!hidden.isEmpty()) {
            card.addView(link("已忽略 " + hidden.size() + " 项 · 点击恢复", () -> {
                String[] names = new String[hidden.size()];
                for (int i = 0; i < names.length; i++) names[i] = hidden.get(i).merchant;
                new AlertDialog.Builder(activity).setTitle("选择要恢复提示的商户")
                        .setItems(names, (dialog, index) -> choose(hidden.get(index), POSSIBLE))
                        .setNegativeButton("取消", null).show();
            }));
        }
        return card;
    }

    private TextView link(String label, Runnable click) {
        TextView view = Ui.text(activity, label, 14, Ui.ACCENT_DARK, Typeface.BOLD);
        view.setMinHeight(Ui.dp(activity, 44));
        view.setGravity(Gravity.CENTER);
        view.setOnClickListener(v -> click.run());
        return view;
    }

    private static LinearLayout.LayoutParams fill() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    }

    private void review(MonthlyBills.Match match) {
        boolean tracked = state(match) == TRACK;
        String[] rows = new String[match.charges.size()];
        for (int i = 0; i < rows.length; i++) {
            Transaction tx = match.charges.get(i);
            rows[i] = TransactionStore.formatDate(tx.occurredAt) + "   ¥" + PaymentParser.formatMoney(tx.amountCents)
                    + "\n" + tx.displayTitle() + " · " + (tx.accountName == null ? "未选账户" : tx.accountName) + "  ›";
        }
        new AlertDialog.Builder(activity)
                .setTitle(match.merchant + "\n连续 " + rows.length + " 个月 · 点击查看原账单")
                .setItems(rows, (d, i) -> activity.startActivity(
                        EditTransactionActivity.intentForTransaction(activity, match.charges.get(i).id)))
                .setPositiveButton(tracked ? "取消确认" : "确认月付", (d, i) -> choose(match, tracked ? POSSIBLE : TRACK))
                .setNeutralButton("忽略商户", (d, i) -> choose(match, IGNORE))
                .setNegativeButton("关闭", null)
                .show();
    }
}
