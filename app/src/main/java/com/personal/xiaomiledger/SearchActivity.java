package com.personal.xiaomiledger;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SearchActivity extends Activity {
    private static final String FILTER_ALL = "all";
    private static final String FILTER_EXPENSE = "expense";
    private static final String FILTER_INCOME = "income";
    private static final String FILTER_TRANSFER = "transfer";
    private static final String FILTER_REFUND = "refund";

    private TransactionStore store;
    private LinearLayout list;
    private LinearLayout summary;
    private LinearLayout filterBar;
    private EditText searchInput;
    private String typeFilter = FILTER_ALL;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applyBackground(this);
        store = new TransactionStore(this);
        buildUi();
        refresh("");
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (searchInput != null) {
            refresh(searchInput.getText().toString());
        }
    }

    @Override
    protected void onDestroy() {
        if (store != null) {
            store.close();
        }
        super.onDestroy();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.pageBgColor(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 18), Ui.statusBarHeight(this) + Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 28));
        Ui.applyBottomNavInset(root, 28);
        scroll.addView(root);

        LinearLayout top = Ui.row(this);
        TextView back = Ui.text(this, "‹", 34, Ui.INK, Typeface.NORMAL);
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(v -> finish());
        top.addView(back, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        TextView title = Ui.text(this, "搜索账单", 22, Ui.INK, Typeface.BOLD);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(top);
        root.addView(Ui.spacer(this, 12));

        searchInput = new EditText(this);
        searchInput.setSingleLine(true);
        searchInput.setHint("搜索：分类、备注、账户、金额");
        searchInput.setTextSize(16);
        searchInput.setTextColor(Ui.INK);
        searchInput.setHintTextColor(Ui.MUTED);
        searchInput.setInputType(InputType.TYPE_CLASS_TEXT);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        searchInput.setBackground(Ui.bg(this, Color.WHITE, 16));
        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            refresh(searchInput.getText().toString());
            return true;
        });
        root.addView(searchInput, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 52)));
        root.addView(Ui.spacer(this, 10));

        Button searchButton = new Button(this);
        searchButton.setText("搜索");
        searchButton.setTextColor(Color.WHITE);
        searchButton.setAllCaps(false);
        searchButton.setBackground(Ui.bg(this, Ui.ACCENT, 14));
        searchButton.setOnClickListener(v -> refresh(searchInput.getText().toString()));
        root.addView(searchButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 48)));
        root.addView(Ui.spacer(this, 10));

        filterBar = Ui.row(this);
        filterBar.setBackground(Ui.strokeBg(this, Ui.PANEL, 14, Ui.LINE));
        filterBar.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        root.addView(filterBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        renderFilterBar();
        root.addView(Ui.spacer(this, 10));

        summary = Ui.card(this);
        root.addView(summary);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);
        setContentView(scroll);
    }

    private void renderFilterBar() {
        if (filterBar == null) return;
        filterBar.removeAllViews();
        String[][] items = {
                {FILTER_ALL, "总账"},
                {FILTER_EXPENSE, "支出"},
                {FILTER_INCOME, "收入"},
                {FILTER_TRANSFER, "转账"},
                {FILTER_REFUND, "退款"}
        };
        for (String[] item : items) {
            final String code = item[0];
            boolean active = code.equals(typeFilter);
            int activeBg = FILTER_EXPENSE.equals(code) ? Ui.WARNING
                    : (FILTER_INCOME.equals(code) ? Ui.SUCCESS
                    : (FILTER_TRANSFER.equals(code) ? Ui.TRANSFER
                    : (FILTER_REFUND.equals(code) ? Ui.ACCENT_DARK : Ui.ACCENT)));
            TextView pill = Ui.text(this, item[1], 13, active ? Color.WHITE : Ui.INK_SUB,
                    active ? Typeface.BOLD : Typeface.NORMAL);
            pill.setGravity(Gravity.CENTER);
            pill.setBackground(active ? Ui.bg(this, activeBg, 10) : null);
            pill.setPadding(0, Ui.dp(this, 7), 0, Ui.dp(this, 7));
            pill.setOnClickListener(v -> {
                if (!code.equals(typeFilter)) {
                    typeFilter = code;
                    renderFilterBar();
                    refresh(searchInput == null ? "" : searchInput.getText().toString());
                }
            });
            filterBar.addView(pill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
    }

    private void refresh(String query) {
        List<Transaction> filtered = store.search(query, FILTER_ALL.equals(typeFilter) ? null : typeFilter, 200);
        renderSummary(filtered);
        renderList(filtered);
    }

    private void renderSummary(List<Transaction> transactions) {
        summary.removeAllViews();
        LinearLayout header = Ui.row(this);
        header.addView(Ui.text(this, "搜索汇总", 20, Ui.INK, Typeface.BOLD), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView count = Ui.text(this, transactions.size() + " 笔账单", 14, Ui.MUTED, Typeface.NORMAL);
        count.setGravity(Gravity.END);
        header.addView(count);
        summary.addView(header);
        summary.addView(Ui.spacer(this, 12));

        long grossExpense = 0, refund = 0, income = 0, adjustment = 0, transfer = 0;
        for (Transaction tx : transactions) {
            if ("income".equals(tx.type)) income += tx.amountCents;
            else if ("expense".equals(tx.type)) grossExpense += tx.amountCents;
            else if ("refund".equals(tx.type)) refund += tx.amountCents;
            else if ("adjustment".equals(tx.type)) adjustment += tx.amountCents;
            else if ("transfer".equals(tx.type)) transfer += tx.amountCents;
        }
        long netExpense = grossExpense - refund;

        LinearLayout row = Ui.row(this);
        row.addView(metric("净支出", TransactionStore.formatMoneySigned(netExpense), Ui.WARNING));
        row.addView(metric("总收入", TransactionStore.formatMoneySigned(income), income >= 0 ? Ui.SUCCESS : Ui.WARNING));
        row.addView(metric("结余", TransactionStore.formatMoneySigned(income - netExpense), Ui.INK));
        summary.addView(row);
        if (refund > 0) summary.addView(Ui.text(this, "退款冲减支出：" + PaymentParser.formatMoney(refund), 13, Ui.ACCENT_DARK, Typeface.NORMAL));
        if (adjustment > 0) summary.addView(Ui.text(this, "平账/调整：" + PaymentParser.formatMoney(adjustment), 13, Ui.MUTED, Typeface.NORMAL));
        if (transfer > 0) summary.addView(Ui.text(this, "内部转账：" + PaymentParser.formatMoney(transfer), 13, Ui.MUTED, Typeface.NORMAL));
    }

    private TextView metric(String label, String value, int color) {
        TextView view = Ui.text(this, label + "\n" + value, 16, color, Typeface.BOLD);
        view.setGravity(Gravity.CENTER);
        view.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return view;
    }

    private void renderList(List<Transaction> transactions) {
        list.removeAllViews();
        if (transactions.isEmpty()) {
            LinearLayout empty = Ui.card(this);
            empty.addView(Ui.text(this, "没有找到匹配账单", 15, Ui.MUTED, Typeface.NORMAL));
            list.addView(empty);
            return;
        }
        Map<String, Long> dayNetExpenseMap = new HashMap<>();
        for (Transaction tx : transactions) {
            String d = TransactionStore.formatDate(tx.occurredAt);
            Long prev = dayNetExpenseMap.get(d);
            long cur = prev == null ? 0L : prev;
            if ("expense".equals(tx.type)) dayNetExpenseMap.put(d, cur + tx.amountCents);
            else if ("refund".equals(tx.type)) dayNetExpenseMap.put(d, cur - tx.amountCents);
        }
        String currentDate = "";
        LinearLayout dayCard = null;
        for (int i = 0; i < transactions.size(); i++) {
            Transaction tx = transactions.get(i);
            String date = TransactionStore.formatDate(tx.occurredAt);
            if (!date.equals(currentDate)) {
                currentDate = date;
                Long dayExpObj = dayNetExpenseMap.get(date);
                long dayExpense = dayExpObj == null ? 0L : dayExpObj;
                dayCard = Ui.card(this);
                LinearLayout header = Ui.row(this);
                header.addView(Ui.text(this, date, 18, Ui.INK, Typeface.BOLD), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                TextView sum = Ui.text(this, dayExpense != 0 ? "支 ¥" + TransactionStore.formatMoneySigned(dayExpense) : "", 15, Ui.INK, Typeface.BOLD);
                sum.setGravity(Gravity.END);
                header.addView(sum);
                dayCard.addView(header);
                dayCard.addView(Ui.spacer(this, 8));
                list.addView(dayCard);
            }
            if (dayCard != null) {
                dayCard.addView(billRow(tx));
                if (i < transactions.size() - 1 && TransactionStore.formatDate(transactions.get(i + 1).occurredAt).equals(currentDate)) {
                    dayCard.addView(Ui.line(this));
                }
            }
        }
    }

    private LinearLayout billRow(Transaction tx) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 11), 0, Ui.dp(this, 11));
        row.setOnClickListener(v -> openTransaction(tx));

        TextView icon = Ui.text(this, billIcon(tx), 15, billColor(tx), Typeface.BOLD);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(Ui.bg(this, billBg(tx), 8));
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38)));

        TextView info = Ui.text(this, title(tx) + "\n" + subTitle(tx), 15, Ui.INK, Typeface.NORMAL);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        infoLp.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
        row.addView(info, infoLp);

        TextView amount = Ui.text(this, amount(tx), 17, billColor(tx), Typeface.BOLD);
        amount.setGravity(Gravity.END);
        row.addView(amount);
        return row;
    }

    private void openTransaction(Transaction tx) {
        if (TransactionStore.isGoldProfitTransaction(tx)) {
            long sellTxId = TransactionStore.goldParentSellTxId(tx);
            if (sellTxId > 0) {
                startActivity(EditTransactionActivity.intentForTransaction(this, sellTxId));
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

    private String title(Transaction tx) {
        if ("adjustment".equals(tx.type)) return "平账";
        if ("transfer".equals(tx.type)) {
            if (tx.confirmTag != null && !tx.confirmTag.isEmpty()) return tx.confirmTag;
            if (tx.category != null && !tx.category.isEmpty() && !"转账".equals(tx.category)) return tx.category;
            return "转账";
        }
        if ("refund".equals(tx.type)) return "退款 · " + safe(tx.category);
        return safe(tx.category);
    }

    private String subTitle(Transaction tx) {
        if ("transfer".equals(tx.type)) return safe(tx.accountName) + " → " + safe(tx.targetAccountName);
        return safe(tx.merchant) + " · " + safe(tx.accountName);
    }

    private String amount(Transaction tx) {
        if ("adjustment".equals(tx.type)) return "调 " + PaymentParser.formatMoney(tx.amountCents);
        if ("transfer".equals(tx.type)) return "转 " + PaymentParser.formatMoney(tx.amountCents);
        if ("income".equals(tx.type)) {
            return tx.amountCents >= 0
                    ? ("+" + PaymentParser.formatMoney(tx.amountCents))
                    : TransactionStore.formatMoneySigned(tx.amountCents);
        }
        if ("refund".equals(tx.type)) return "+" + PaymentParser.formatMoney(tx.amountCents);
        return "-" + PaymentParser.formatMoney(tx.amountCents);
    }

    private String billIcon(Transaction tx) {
        if ("income".equals(tx.type)) return "收";
        if ("refund".equals(tx.type)) return "退";
        if ("transfer".equals(tx.type)) return "转";
        if ("adjustment".equals(tx.type)) return "调";
        return "支";
    }

    private int billColor(Transaction tx) {
        if ("income".equals(tx.type)) return tx.amountCents >= 0 ? Ui.SUCCESS : Ui.WARNING;
        if ("refund".equals(tx.type)) return Ui.SUCCESS;
        if ("transfer".equals(tx.type)) return Ui.TRANSFER;
        if ("adjustment".equals(tx.type)) return Ui.MUTED;
        return Ui.WARNING;
    }

    private int billBg(Transaction tx) {
        if ("income".equals(tx.type)) return tx.amountCents >= 0 ? Ui.INCOME_BG : Ui.EXPENSE_BG;
        if ("refund".equals(tx.type)) return Ui.INCOME_BG;
        if ("transfer".equals(tx.type)) return Ui.TRANSFER_BG;
        if ("adjustment".equals(tx.type)) return Ui.ADJUST_BG;
        return Ui.EXPENSE_BG;
    }

    private String safe(String value) {
        return value == null || value.isEmpty() ? "未填写" : value;
    }
}
