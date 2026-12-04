package com.personal.xiaomiledger;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;

public class AdjustBalanceActivity extends Activity {
    static final String EXTRA_ACCOUNT = "account";

    private Spinner accountSpinner;
    private EditText balanceInput;
    private TransactionStore store;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applyBackground(this);
        store = new TransactionStore(this);
        buildUi();
    }

    @Override
    protected void onDestroy() {
        if (store != null) {
            store.close();
        }
        super.onDestroy();
    }

    static Intent intentForAccount(Context context, String accountName) {
        Intent intent = new Intent(context, AdjustBalanceActivity.class);
        intent.putExtra(EXTRA_ACCOUNT, accountName);
        return intent;
    }

    private void buildUi() {
        ScrollView scrollView = new ScrollView(this);
        scrollView.setBackgroundColor(Ui.pageBgColor(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 20), Ui.statusBarHeight(this) + Ui.dp(this, 18), Ui.dp(this, 20), Ui.dp(this, 24));
        Ui.applyBottomNavInset(root, 24);
        scrollView.addView(root);

        root.addView(Ui.text(this, "调整账户余额", 30, Ui.INK, Typeface.BOLD));
        root.addView(Ui.text(this, "用于录入当前真实余额，例如银行卡、微信零钱、京东金融余额（基金与黄金池请在持仓页调整）。", 14, Ui.MUTED, Typeface.NORMAL));
        root.addView(Ui.spacer(this, 18));

        LinearLayout card = Ui.card(this);
        root.addView(card);

        card.addView(label("账户"));
        List<String> accountNames = store.cashAccountNames(false);
        accountSpinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, accountNames);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        accountSpinner.setAdapter(adapter);
        selectSpinner(accountSpinner, getIntent().getStringExtra(EXTRA_ACCOUNT));
        accountSpinner.setBackground(Ui.strokeBg(this, Color.WHITE, 12, Ui.LINE));
        card.addView(accountSpinner);

        card.addView(label("当前真实余额"));
        balanceInput = new EditText(this);
        balanceInput.setHint("例如 827.47");
        balanceInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        balanceInput.setTextColor(Ui.INK);
        balanceInput.setHintTextColor(Ui.MUTED);
        balanceInput.setBackground(Ui.strokeBg(this, Color.WHITE, 12, Ui.LINE));
        balanceInput.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        balanceInput.setMinHeight(Ui.dp(this, 48));
        card.addView(balanceInput);

        Button save = new Button(this);
        save.setText("保存余额");
        save.setTextColor(Color.WHITE);
        save.setBackground(Ui.bg(this, Ui.ACCENT, 14));
        save.setOnClickListener(v -> save());
        root.addView(save, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 50)));

        root.addView(Ui.spacer(this, 10));
        Button cancel = new Button(this);
        cancel.setText("取消");
        cancel.setTextColor(Ui.INK);
        cancel.setBackground(Ui.strokeBg(this, Color.WHITE, 14, Ui.LINE));
        cancel.setOnClickListener(v -> finish());
        root.addView(cancel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 48)));

        setContentView(scrollView);
    }

    private TextView label(String text) {
        TextView label = Ui.text(this, text, 13, Ui.MUTED, Typeface.BOLD);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
        label.setLayoutParams(params);
        return label;
    }

    private void selectSpinner(Spinner spinner, String value) {
        if (value == null || value.length() == 0 || spinner.getAdapter() == null) {
            return;
        }
        for (int i = 0; i < spinner.getAdapter().getCount(); i++) {
            Object item = spinner.getAdapter().getItem(i);
            if (value.equals(String.valueOf(item))) {
                spinner.setSelection(i);
                return;
            }
        }
    }

    private void save() {
        if (accountSpinner.getSelectedItem() == null) {
            Toast.makeText(this, "没有可调整的资金账户", Toast.LENGTH_SHORT).show();
            return;
        }
        Long cents = parseAmount(balanceInput.getText().toString());
        if (cents == null) {
            Toast.makeText(this, "请输入正确余额（最多两位小数）", Toast.LENGTH_SHORT).show();
            return;
        }
        String account = String.valueOf(accountSpinner.getSelectedItem());
        long delta = store.setAccountBalance(account, cents);
        AutoSaveManager.refreshWidgets(this);
        Toast.makeText(this, "已平账，变动 " + TransactionStore.formatMoneySigned(delta) + " 元", Toast.LENGTH_SHORT).show();
        finish();
    }

    private Long parseAmount(String value) {
        return TransactionStore.parseYuanToCents(value);
    }
}
