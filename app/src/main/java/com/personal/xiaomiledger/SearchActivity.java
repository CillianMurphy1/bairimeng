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
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class SearchActivity extends Activity {
    private static final String FILTER_ALL = "all";
    private static final String FILTER_EXPENSE = "expense";
    private static final String FILTER_INCOME = "income";
    private static final String FILTER_TRANSFER = "transfer";
    private static final String FILTER_REFUND = "refund";

    private TransactionStore store;
    private ListView list;
    private LinearLayout summary;
    private LinearLayout filterBar;
    private EditText searchInput;
    private String typeFilter = FILTER_ALL;
    private int firstRow;
    private int firstTop;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applyBackground(this);
        store = new TransactionStore(this);
        if (savedInstanceState != null) typeFilter = savedInstanceState.getString("filter", FILTER_ALL);
        buildUi();
        if (savedInstanceState != null) {
            searchInput.setText(savedInstanceState.getString("query", ""));
            firstRow = savedInstanceState.getInt("firstRow");
            firstTop = savedInstanceState.getInt("firstTop");
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        rememberPosition();
        state.putInt("firstRow", firstRow);
        state.putInt("firstTop", firstTop);
        state.putString("filter", typeFilter);
        state.putString("query", searchInput.getText().toString());
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh(searchInput.getText().toString());
        int index = Math.min(firstRow, list.getCount() - 1);
        if (index > 0 || firstTop != 0) list.setSelectionFromTop(index, firstTop);
    }

    private void rememberPosition() {
        if (list.getChildCount() == 0) return;
        firstRow = list.getFirstVisiblePosition();
        firstTop = list.getChildAt(0).getTop() - list.getListPaddingTop();
    }

    @Override
    protected void onPause() {
        rememberPosition();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (store != null) {
            store.close();
        }
        super.onDestroy();
    }

    private void buildUi() {
        list = new ListView(this);
        list.setDivider(null);
        list.setBackgroundColor(Ui.pageBgColor(this));
        list.setPadding(Ui.dp(this, 16), Ui.statusBarHeight(this) + Ui.dp(this, 12), Ui.dp(this, 16), 0);
        list.setClipToPadding(true);
        Ui.applyBottomNavInset(list, 28);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        list.addHeaderView(root, null, false);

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
        searchInput.setHint("分类、商户、备注或精确金额（元）");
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

        setContentView(list);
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
        List<Transaction> filtered = store.search(query, typeFilter, 0);
        renderSummary(filtered);
        list.setAdapter(new BillAdapter(filtered));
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
        if (transactions.isEmpty()) summary.addView(Ui.text(this, "没有找到匹配账单", 14, Ui.MUTED, Typeface.NORMAL));
        if (adjustment > 0) summary.addView(Ui.text(this, "平账/调整：" + PaymentParser.formatMoney(adjustment), 13, Ui.MUTED, Typeface.NORMAL));
        if (transfer > 0) summary.addView(Ui.text(this, "内部转账：" + PaymentParser.formatMoney(transfer), 13, Ui.MUTED, Typeface.NORMAL));
    }

    private TextView metric(String label, String value, int color) {
        TextView view = Ui.text(this, label + "\n" + value, 16, color, Typeface.BOLD);
        view.setGravity(Gravity.CENTER);
        view.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return view;
    }

    // Group once. Recycle only visible rows, even when the total covers years of bills.
    private final class BillAdapter extends BaseAdapter {
        private final List<Transaction> items;
        private final String[] headers;

        BillAdapter(List<Transaction> items) {
            this.items = items;
            headers = new String[items.size()];
            SimpleDateFormat day = new SimpleDateFormat("yyyy.MM.dd E", Locale.CHINA);
            String date = null;
            int start = 0;
            long sum = 0;
            for (int i = 0; i <= items.size(); i++) {
                Transaction tx = i < items.size() ? items.get(i) : null;
                String next = tx == null ? null : day.format(new Date(tx.occurredAt));
                if (date == null || !date.equals(next)) {
                    if (date != null) headers[start] = date + "     " + dayTotal(sum);
                    start = i;
                    date = next;
                    sum = 0;
                }
                if (tx == null) break;
                if ("expense".equals(tx.type)) sum += tx.amountCents;
                else if ("refund".equals(tx.type)) sum -= tx.amountCents;
                else if (tx.type.equals(typeFilter)) sum += tx.amountCents;
            }
        }

        private String dayTotal(long sum) {
            if (FILTER_INCOME.equals(typeFilter)) return "收入 ¥" + TransactionStore.formatMoneySigned(sum);
            if (FILTER_TRANSFER.equals(typeFilter)) return "转账 ¥" + PaymentParser.formatMoney(sum);
            if (sum < 0) return (FILTER_REFUND.equals(typeFilter) ? "退款" : "净退款") + " ¥" + PaymentParser.formatMoney(-sum);
            return "净支出 ¥" + PaymentParser.formatMoney(sum);
        }

        @Override public int getCount() { return items.size(); }
        @Override public Transaction getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return getItem(position).id; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            BillRow row = recycled instanceof BillRow ? (BillRow) recycled : new BillRow();
            row.bind(getItem(position), headers[position]);
            return row;
        }
    }

    private final class BillRow extends LinearLayout {
        final TextView header, icon, info, money;
        final LinearLayout row;

        BillRow() {
            super(SearchActivity.this);
            setOrientation(VERTICAL);
            header = Ui.text(getContext(), "", 14, Ui.INK_SUB, Typeface.BOLD);
            header.setPadding(0, Ui.dp(getContext(), 14), 0, Ui.dp(getContext(), 8));
            addView(header);
            row = Ui.row(getContext());
            int gap = Ui.dp(getContext(), 10);
            row.setPadding(gap, gap, gap, gap);
            row.setBackground(Ui.bg(getContext(), Ui.PANEL, 10));
            icon = Ui.text(getContext(), "", 15, Ui.INK, Typeface.BOLD);
            icon.setGravity(Gravity.CENTER);
            row.addView(icon, new LayoutParams(Ui.dp(getContext(), 36), Ui.dp(getContext(), 36)));
            info = Ui.text(getContext(), "", 14, Ui.INK, Typeface.NORMAL);
            info.setPadding(gap, 0, gap, 0);
            info.setMaxLines(4);
            info.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(info, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
            money = Ui.text(getContext(), "", 16, Ui.INK, Typeface.BOLD);
            row.addView(money);
            addView(row);
            addView(Ui.line(getContext()));
        }

        void bind(Transaction tx, String heading) {
            header.setVisibility(heading == null ? GONE : VISIBLE);
            header.setText(heading);
            icon.setText(billIcon(tx));
            icon.setTextColor(billColor(tx));
            icon.setBackground(Ui.bg(getContext(), billBg(tx), 8));
            info.setText(String.join("\n", tx.displayTitle(), subTitle(tx)));
            money.setText(amount(tx));
            money.setTextColor(billColor(tx));
            row.setOnClickListener(v -> openTransaction(tx));
        }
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

    private String subTitle(Transaction tx) {
        if ("transfer".equals(tx.type)) return safe(tx.accountName) + " → " + safe(tx.targetAccountName);
        String merchant = Purpose.clean(tx.merchant);
        String note = Purpose.clean(tx.note);
        String label = (merchant.isEmpty() ? "" : merchant + " · ") + safe(tx.accountName);
        return note.isEmpty() || note.equals(merchant) ? label : label + "\n" + note;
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
