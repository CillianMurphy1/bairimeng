package com.personal.xiaomiledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

public class EditTransactionActivity extends Activity {
    private static final String EXTRA_TYPE = "type";
    private static final String EXTRA_AMOUNT_CENTS = "amount_cents";
    private static final String EXTRA_SOURCE_APP = "source_app";
    private static final String EXTRA_MERCHANT = "merchant";
    private static final String EXTRA_RAW_TEXT = "raw_text";
    private static final String EXTRA_NOTIFICATION_KEY = "notification_key";
    private static final String EXTRA_DEDUPE_KEY = "dedupe_key";
    private static final String EXTRA_OCCURRED_AT = "occurred_at";
    private static final String EXTRA_TITLE = "title";
    private static final String EXTRA_TRANSACTION_ID = "transaction_id";

    private EditText amountInput;
    private EditText merchantInput;
    private EditText noteInput;
    private Spinner typeSpinner;
    private TextView accountLabel;
    private Spinner accountSpinner;
    private TextView targetAccountLabel;
    private Spinner targetAccountSpinner;
    private LinearLayout transferPreviewBar;
    private TextView transferPreviewText;
    private CheckBox syncTargetBalanceCheck;
    private CheckBox syncGoldPoolCheck;
    private TextView categoryLabel;
    private Spinner categorySpinner;
    private EditText sourceInput;
    private TransactionStore store;
    private Transaction editingTransaction;
    private Transaction deletedTransaction;
    private LinearLayout undoBar;
    private Button saveButton;
    private Button deleteButton;
    private String currentCategoryType = "expense";
    private String desiredCategory = "";
    private boolean goldCheckInitialized;
    private boolean targetAutoPicked;
    private boolean swappingAccounts;
    private String lastFromAccount = "";
    private String lastToAccount = "";
    private final Handler undoHandler = new Handler(Looper.getMainLooper());
    private Runnable undoRunnable;

    static Intent intentForPayment(Context context, ParsedPayment payment) {
        Intent intent = new Intent(context, EditTransactionActivity.class);
        intent.putExtra(EXTRA_TYPE, payment.type);
        intent.putExtra(EXTRA_AMOUNT_CENTS, payment.amountCents);
        intent.putExtra(EXTRA_SOURCE_APP, payment.sourceApp);
        intent.putExtra(EXTRA_MERCHANT, payment.merchant);
        intent.putExtra(EXTRA_RAW_TEXT, payment.rawText);
        intent.putExtra(EXTRA_NOTIFICATION_KEY, payment.notificationKey);
        intent.putExtra(EXTRA_OCCURRED_AT, payment.occurredAt);
        return intent;
    }

    static Intent intentForManual(Context context, String type) {
        Intent intent = new Intent(context, EditTransactionActivity.class);
        intent.putExtra(EXTRA_TYPE, type);
        intent.putExtra(EXTRA_SOURCE_APP, "手动");
        intent.putExtra(EXTRA_OCCURRED_AT, System.currentTimeMillis());
        intent.putExtra(EXTRA_TITLE, "income".equals(type) ? "记一笔收入" : "记一笔支出");
        return intent;
    }

    static Intent intentForTransaction(Context context, long transactionId) {
        Intent intent = new Intent(context, EditTransactionActivity.class);
        intent.putExtra(EXTRA_TRANSACTION_ID, transactionId);
        intent.putExtra(EXTRA_TITLE, "修改账单");
        return intent;
    }

    static Intent intentForLogRecovery(Context context, AutoRecordLog log) {
        Intent intent = new Intent(context, EditTransactionActivity.class);
        String raw = log.rawText == null ? "" : log.rawText;
        String recoveredType;
        if (PaymentParser.isExplicitRefundNotice(raw) || raw.contains("退款")) {
            recoveredType = "refund";
        } else {
            String bankDir = PaymentParser.detectBankType(raw);
            if ("income".equals(bankDir) || "expense".equals(bankDir) || "refund".equals(bankDir)) {
                recoveredType = bankDir;
            } else {
                boolean income = raw.contains("卖金") || raw.contains("赎回") || raw.contains("卖出")
                        || raw.contains("入账") || raw.contains("收入");
                recoveredType = income ? "income" : "expense";
            }
        }
        long amountCents = log.amountCents;
        if (amountCents <= 0 && raw.length() > 0) {
            Long recovered = (raw.contains("黄金") || raw.contains("买金") || raw.contains("卖金") || raw.contains("积存金"))
                    ? PaymentParser.findGoldAmount(raw)
                    : PaymentParser.findPreferredAmount(raw);
            if (recovered != null && recovered > 0) {
                amountCents = recovered;
            }
        }
        intent.putExtra(EXTRA_TYPE, recoveredType);
        intent.putExtra(EXTRA_AMOUNT_CENTS, amountCents);
        intent.putExtra(EXTRA_SOURCE_APP, log.sourceApp == null ? "" : log.sourceApp);
        intent.putExtra(EXTRA_RAW_TEXT, raw);
        String dedupe = log.dedupeKey == null ? "" : log.dedupeKey.trim();
        if (dedupe.length() > 0) {
            intent.putExtra(EXTRA_DEDUPE_KEY, dedupe);
            if (dedupe.startsWith("notify:") || dedupe.startsWith("access:")) {
                intent.putExtra(EXTRA_NOTIFICATION_KEY, dedupe);
            } else {
                intent.putExtra(EXTRA_NOTIFICATION_KEY, "log:" + log.id);
            }
        } else if (log.id > 0) {
            intent.putExtra(EXTRA_NOTIFICATION_KEY, "log:" + log.id);
        }
        intent.putExtra(EXTRA_OCCURRED_AT, log.createdAt > 0 ? log.createdAt : System.currentTimeMillis());
        intent.putExtra(EXTRA_TITLE, "补录 / 修改识别消息");
        return intent;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applyBackground(this);
        store = new TransactionStore(this);
        buildUi();
        fillFromIntent();
    }

    @Override
    protected void onDestroy() {
        if (undoRunnable != null) {
            undoHandler.removeCallbacks(undoRunnable);
            undoRunnable = null;
        }
        if (store != null) {
            store.close();
        }
        super.onDestroy();
    }

    private void buildUi() {
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.setBackgroundColor(Ui.pageBgColor(this));
        ScrollView scrollView = new ScrollView(this);
        scrollView.setBackgroundColor(Color.TRANSPARENT);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 20), Ui.statusBarHeight(this) + Ui.dp(this, 16), Ui.dp(this, 20), Ui.dp(this, 76));
        Ui.applyBottomNavInset(root, 76);
        scrollView.addView(root);
        frame.addView(scrollView, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        String title = getIntent().getStringExtra(EXTRA_TITLE);
        if (title == null || title.length() == 0) {
            title = "确认记账";
        }
        root.addView(Ui.text(this, title, 30, Ui.INK, Typeface.BOLD));
        root.addView(Ui.text(this, "金额会同步到所选账户余额，未确认账户不会改资产。", 14, Ui.MUTED, Typeface.NORMAL));
        root.addView(Ui.spacer(this, 18));

        LinearLayout card = Ui.card(this);
        root.addView(card);

        amountInput = editText("金额");
        amountInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        amountInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                updateTransferPreview();
            }
        });
        card.addView(label("金额"));
        card.addView(amountInput);

        typeSpinner = spinner(new String[]{"支出", "收入", "内部转账（不计收支）", "退款（按分类冲减支出）"});
        card.addView(label("类型"));
        card.addView(typeSpinner);

        accountSpinner = spinner(store.cashAccountNames(true).toArray(new String[0]));
        accountLabel = label("扣款/入账账户");
        card.addView(accountLabel);
        card.addView(accountSpinner);

        transferPreviewBar = Ui.row(this);
        transferPreviewBar.setBackground(Ui.strokeBg(this, Ui.ACCENT_SOFT, 12, Ui.ACCENT));
        transferPreviewBar.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        transferPreviewBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams previewBarLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        previewBarLp.setMargins(0, Ui.dp(this, 10), 0, 0);
        transferPreviewText = Ui.text(this, "", 13, Ui.ACCENT_DARK, Typeface.BOLD);
        transferPreviewBar.addView(transferPreviewText,
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView swapBtn = Ui.text(this, "⇄ 互换方向", 12, Color.WHITE, Typeface.BOLD);
        swapBtn.setBackground(Ui.bg(this, Ui.ACCENT, 999));
        swapBtn.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        swapBtn.setOnClickListener(v -> swapTransferAccounts());
        transferPreviewBar.addView(swapBtn);
        card.addView(transferPreviewBar, previewBarLp);

        targetAccountSpinner = spinner(store.cashAccountNames(false).toArray(new String[0]));
        targetAccountLabel = label("转入账户（+增加余额）");
        targetAccountLabel.setVisibility(View.GONE);
        targetAccountSpinner.setVisibility(View.GONE);
        card.addView(targetAccountLabel);
        card.addView(targetAccountSpinner);

        syncTargetBalanceCheck = new CheckBox(this);
        syncTargetBalanceCheck.setText("同步增减对方账户余额（取消勾选仅改类型，不重复加减已平账账户）");
        syncTargetBalanceCheck.setTextSize(12);
        syncTargetBalanceCheck.setTextColor(Ui.INK_SUB);
        syncTargetBalanceCheck.setChecked(true);
        syncTargetBalanceCheck.setVisibility(View.GONE);
        LinearLayout.LayoutParams targetCheckLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        targetCheckLp.setMargins(0, Ui.dp(this, 6), 0, 0);
        card.addView(syncTargetBalanceCheck, targetCheckLp);

        syncGoldPoolCheck = new CheckBox(this);
        syncGoldPoolCheck.setText("转为「黄金交易池」买金/卖金（买金不计支出，卖金核销并统计收益入收入）");
        syncGoldPoolCheck.setTextSize(13);
        syncGoldPoolCheck.setTextColor(Ui.ACCENT);
        syncGoldPoolCheck.setChecked(false);
        syncGoldPoolCheck.setVisibility(View.GONE);
        LinearLayout.LayoutParams checkLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        checkLp.setMargins(0, Ui.dp(this, 8), 0, 0);
        card.addView(syncGoldPoolCheck, checkLp);

        accountSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                updateGoldPoolCheckVisibility();
                if (swappingAccounts) return;
                String currentFrom = accountSpinner.getSelectedItem() == null
                        ? "" : String.valueOf(accountSpinner.getSelectedItem());
                if (isTransferSelected()) {
                    String currentTo = targetAccountSpinner.getSelectedItem() == null
                            ? "" : String.valueOf(targetAccountSpinner.getSelectedItem());
                    if (!currentFrom.isEmpty() && currentFrom.equals(currentTo)) {
                        if (!lastFromAccount.isEmpty() && !lastFromAccount.equals(currentFrom)
                                && !"未确认账户".equals(lastFromAccount)) {
                            swappingAccounts = true;
                            selectSpinner(targetAccountSpinner, lastFromAccount);
                            swappingAccounts = false;
                        } else {
                            pickDefaultTransferTarget();
                        }
                    } else if (!targetAutoPicked) {
                        pickDefaultTransferTarget();
                    }
                }
                lastFromAccount = currentFrom;
                lastToAccount = targetAccountSpinner.getSelectedItem() == null
                        ? "" : String.valueOf(targetAccountSpinner.getSelectedItem());
                updateTransferPreview();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        targetAccountSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (swappingAccounts) return;
                String currentTo = targetAccountSpinner.getSelectedItem() == null
                        ? "" : String.valueOf(targetAccountSpinner.getSelectedItem());
                if (isTransferSelected()) {
                    String currentFrom = accountSpinner.getSelectedItem() == null
                            ? "" : String.valueOf(accountSpinner.getSelectedItem());
                    if (!currentTo.isEmpty() && currentTo.equals(currentFrom)
                            && !lastToAccount.isEmpty() && !lastToAccount.equals(currentTo)) {
                        swappingAccounts = true;
                        selectSpinner(accountSpinner, lastToAccount);
                        swappingAccounts = false;
                        targetAutoPicked = true;
                    }
                }
                lastFromAccount = accountSpinner.getSelectedItem() == null
                        ? "" : String.valueOf(accountSpinner.getSelectedItem());
                lastToAccount = currentTo;
                updateTransferPreview();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        categorySpinner = spinner(categoryValues("expense", ""));
        categoryLabel = label("分类");
        card.addView(categoryLabel);
        card.addView(categorySpinner);
        typeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, android.view.View view, int position, long id) {
                updateTransferUiVisibility();
                if (position == 0 || position == 1 || position == 3) {
                    String targetType = position == 1 ? "income" : (position == 3 ? "refund" : "expense");
                    if (!targetType.equals(currentCategoryType)) {
                        setCategoryOptions(targetType, position == 3 ? desiredCategory : "");
                    }
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        sourceInput = editText("来源 App");
        card.addView(label("来源"));
        card.addView(sourceInput);

        merchantInput = editText("商户或对象");
        card.addView(label("商户/对象"));
        card.addView(merchantInput);

        noteInput = editText("备注");
        noteInput.setMinLines(3);
        noteInput.setGravity(Gravity.TOP | Gravity.START);
        card.addView(label("备注"));
        card.addView(noteInput);

        saveButton = new Button(this);
        saveButton.setText("保存");
        saveButton.setTextColor(Color.WHITE);
        saveButton.setBackground(Ui.bg(this, Ui.ACCENT, 14));
        saveButton.setOnClickListener(v -> save());
        root.addView(saveButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 50)));

        root.addView(Ui.spacer(this, 10));

        // delete button — only when editing
        deleteButton = new Button(this);
        deleteButton.setText("删除账单");
        deleteButton.setTextColor(Color.WHITE);
        deleteButton.setBackground(Ui.bg(this, Ui.WARNING, 14));
        deleteButton.setOnClickListener(v -> confirmDelete());
        root.addView(deleteButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 48)));

        root.addView(Ui.spacer(this, 10));

        Button cancelButton = new Button(this);
        cancelButton.setText("取消");
        cancelButton.setTextColor(Ui.INK);
        cancelButton.setBackground(Ui.strokeBg(this, Color.WHITE, 14, Ui.LINE));
        cancelButton.setOnClickListener(v -> finish());
        root.addView(cancelButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 48)));

        // ── undo bar（固定悬浮于底部，删除后无需滚动即可直接撤销） ──
        undoBar = new LinearLayout(this);
        undoBar.setOrientation(LinearLayout.HORIZONTAL);
        undoBar.setGravity(Gravity.CENTER_VERTICAL);
        undoBar.setBackground(Ui.bg(this, Color.rgb(50, 50, 50), 12));
        undoBar.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10));
        undoBar.setVisibility(View.GONE);
        TextView undoText = Ui.text(this, "已删除", 15, Color.WHITE, Typeface.NORMAL);
        undoBar.addView(undoText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView undoBtn = Ui.text(this, "撤销", 15, Ui.ACCENT_GOLD, Typeface.BOLD);
        undoBtn.setGravity(Gravity.CENTER);
        undoBtn.setPadding(Ui.dp(this, 14), Ui.dp(this, 6), Ui.dp(this, 14), Ui.dp(this, 6));
        undoBtn.setOnClickListener(v -> undoDelete());
        undoBar.addView(undoBtn);
        android.widget.FrameLayout.LayoutParams undoLp = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        undoLp.setMargins(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 16));
        frame.addView(undoBar, undoLp);
        Ui.applyBottomMarginInset(undoBar, 16);

        setContentView(frame);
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

    private EditText editText(String hint) {
        EditText editText = new EditText(this);
        editText.setHint(hint);
        editText.setSingleLine(false);
        editText.setTextColor(Ui.INK);
        editText.setHintTextColor(Ui.MUTED);
        editText.setBackground(Ui.strokeBg(this, Color.WHITE, 12, Ui.LINE));
        editText.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        editText.setMinHeight(Ui.dp(this, 48));
        return editText;
    }

    private Spinner spinner(String[] values) {
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setBackground(Ui.strokeBg(this, Color.WHITE, 12, Ui.LINE));
        return spinner;
    }

    private void fillFromIntent() {
        Intent intent = getIntent();
        long transactionId = intent.getLongExtra(EXTRA_TRANSACTION_ID, 0);
        if (transactionId > 0) {
            editingTransaction = store.transactionById(transactionId);
            if (editingTransaction == null) {
                Toast.makeText(this, "账单不存在", Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            fillFromTransaction(editingTransaction);
            return;
        }
        long amountCents = intent.getLongExtra(EXTRA_AMOUNT_CENTS, 0);
        if (amountCents > 0) {
            amountInput.setText(PaymentParser.formatMoney(amountCents));
        }
        String type = intent.getStringExtra(EXTRA_TYPE);
        boolean isRefund = "refund".equals(type);
        boolean isIncome = "income".equals(type);
        String sourceApp = intent.getStringExtra(EXTRA_SOURCE_APP);
        sourceInput.setText(sourceApp == null ? "" : sourceApp);
        String merchant = intent.getStringExtra(EXTRA_MERCHANT);
        merchantInput.setText(merchant == null ? "" : merchant);
        String rawText = intent.getStringExtra(EXTRA_RAW_TEXT);
        noteInput.setText(rawText == null ? "" : rawText);
        String catType = isRefund ? "refund" : (isIncome ? "income" : "expense");
        String inferredCat = ClassificationRules.inferCategory(rawText, sourceApp, merchant, isIncome ? "income" : "expense");
        desiredCategory = isRefund ? (inferredCat == null || "其它".equals(inferredCat) ? "退款" : inferredCat) : (inferredCat == null ? "" : inferredCat);
        setCategoryOptions(catType, desiredCategory);
        typeSpinner.setSelection("transfer".equals(type) ? 2 : (isRefund ? 3 : (isIncome ? 1 : 0)));
        String account = store.inferAccount(rawText, sourceApp);
        if ("未确认账户".equals(account)) {
            account = store.inferAccount(merchant, sourceApp);
        }
        ensureSpinnerContains(accountSpinner, account);
        selectSpinner(accountSpinner, account);
        syncGoldPoolCheck.setChecked(looksLikeGoldContext(rawText, sourceApp, merchant));
        goldCheckInitialized = true;
        updateTransferUiVisibility();
        updateGoldPoolCheckVisibility();
        deleteButton.setVisibility(View.GONE);
    }

    private boolean isTransferSelected() {
        return typeSpinner != null && typeSpinner.getSelectedItemPosition() == 2;
    }

    private void updateTransferUiVisibility() {
        boolean transfer = isTransferSelected();
        if (accountLabel != null) {
            accountLabel.setText(transfer ? "转出账户（−扣减余额）" : "扣款/入账账户");
        }
        if (transferPreviewBar != null) {
            transferPreviewBar.setVisibility(transfer ? View.VISIBLE : View.GONE);
        }
        if (targetAccountLabel != null) {
            targetAccountLabel.setVisibility(transfer ? View.VISIBLE : View.GONE);
        }
        if (targetAccountSpinner != null) {
            targetAccountSpinner.setVisibility(transfer ? View.VISIBLE : View.GONE);
        }
        if (categoryLabel != null) {
            categoryLabel.setVisibility(transfer ? View.GONE : View.VISIBLE);
        }
        if (categorySpinner != null) {
            categorySpinner.setVisibility(transfer ? View.GONE : View.VISIBLE);
        }
        if (syncTargetBalanceCheck != null) {
            boolean convertingExisting = transfer
                    && editingTransaction != null
                    && !"transfer".equals(editingTransaction.type);
            syncTargetBalanceCheck.setVisibility(convertingExisting ? View.VISIBLE : View.GONE);
        }
        if (transfer && !targetAutoPicked) {
            pickDefaultTransferAccounts();
        }
        updateTransferPreview();
        updateGoldPoolCheckVisibility();
    }

    private void swapTransferAccounts() {
        if (accountSpinner == null || targetAccountSpinner == null) return;
        if (!accountSpinner.isEnabled() || !targetAccountSpinner.isEnabled()) {
            Toast.makeText(this, "黄金交易池关联账单不可互换账户", Toast.LENGTH_SHORT).show();
            return;
        }
        String from = accountSpinner.getSelectedItem() == null ? "" : String.valueOf(accountSpinner.getSelectedItem());
        String to = targetAccountSpinner.getSelectedItem() == null ? "" : String.valueOf(targetAccountSpinner.getSelectedItem());
        if (from.isEmpty() || to.isEmpty() || from.equals(to) || "未确认账户".equals(from)) {
            return;
        }
        swappingAccounts = true;
        try {
            ensureSpinnerContains(accountSpinner, to);
            ensureSpinnerContains(targetAccountSpinner, from);
            selectSpinner(accountSpinner, to);
            selectSpinner(targetAccountSpinner, from);
            targetAutoPicked = true;
            lastFromAccount = to;
            lastToAccount = from;
        } finally {
            swappingAccounts = false;
        }
        updateTransferPreview();
    }

    private void updateTransferPreview() {
        if (transferPreviewText == null || !isTransferSelected()) return;
        String from = accountSpinner == null || accountSpinner.getSelectedItem() == null
                ? "" : String.valueOf(accountSpinner.getSelectedItem());
        String to = targetAccountSpinner == null || targetAccountSpinner.getSelectedItem() == null
                ? "" : String.valueOf(targetAccountSpinner.getSelectedItem());
        Long cents = amountInput == null ? null : parseAmount(amountInput.getText().toString());
        String amtStr = (cents != null && cents > 0) ? ("¥" + PaymentParser.formatMoney(cents)) : "金额";
        transferPreviewText.setText(from + " (−" + amtStr + ") → " + to + " (+" + amtStr + ")");
    }

    private void pickDefaultTransferAccounts() {
        if (targetAccountSpinner == null || targetAccountSpinner.getCount() == 0) return;
        // 若正在将「收入/退款」账单转为内部转账，原账户应默认作为「转入账户」，对方（默认支付宝余额/中国银行）作为「转出账户」
        if (editingTransaction != null
                && ("income".equals(editingTransaction.type) || "refund".equals(editingTransaction.type))
                && editingTransaction.accountName != null && !editingTransaction.accountName.isEmpty()) {
            swappingAccounts = true;
            try {
                String originalTo = editingTransaction.accountName;
                ensureSpinnerContains(targetAccountSpinner, originalTo);
                selectSpinner(targetAccountSpinner, originalTo);
                String preferredFrom = TransactionStore.ALIPAY_BALANCE_ACCOUNT.equals(originalTo)
                        ? "中国银行" : TransactionStore.ALIPAY_BALANCE_ACCOUNT;
                if (!preferredFrom.equals(originalTo)) {
                    selectSpinner(accountSpinner, preferredFrom);
                }
                if (originalTo.equals(String.valueOf(accountSpinner.getSelectedItem()))) {
                    for (int i = 0; i < accountSpinner.getCount(); i++) {
                        String cand = String.valueOf(accountSpinner.getItemAtPosition(i));
                        if (!cand.equals(originalTo) && !"未确认账户".equals(cand)) {
                            accountSpinner.setSelection(i);
                            break;
                        }
                    }
                }
                targetAutoPicked = true;
                lastFromAccount = String.valueOf(accountSpinner.getSelectedItem());
                lastToAccount = originalTo;
            } finally {
                swappingAccounts = false;
            }
            return;
        }
        pickDefaultTransferTarget();
    }

    private void pickDefaultTransferTarget() {
        if (targetAccountSpinner == null || targetAccountSpinner.getCount() == 0) return;
        swappingAccounts = true;
        try {
            String from = accountSpinner == null ? "" : String.valueOf(accountSpinner.getSelectedItem());
            String preferred = TransactionStore.ALIPAY_BALANCE_ACCOUNT.equals(from) ? "中国银行" : TransactionStore.ALIPAY_BALANCE_ACCOUNT;
            if (!preferred.equals(from)) {
                for (int i = 0; i < targetAccountSpinner.getCount(); i++) {
                    if (preferred.equals(String.valueOf(targetAccountSpinner.getItemAtPosition(i)))) {
                        targetAccountSpinner.setSelection(i);
                        lastFromAccount = from;
                        lastToAccount = preferred;
                        return;
                    }
                }
            }
            for (int i = 0; i < targetAccountSpinner.getCount(); i++) {
                String cand = String.valueOf(targetAccountSpinner.getItemAtPosition(i));
                if (!cand.equals(from)) {
                    targetAccountSpinner.setSelection(i);
                    lastFromAccount = from;
                    lastToAccount = cand;
                    return;
                }
            }
        } finally {
            swappingAccounts = false;
        }
    }

    private static boolean looksLikeGoldContext(String rawText, String sourceApp, String merchant) {
        String text = (rawText == null ? "" : rawText) + " "
                + (sourceApp == null ? "" : sourceApp) + " "
                + (merchant == null ? "" : merchant);
        return text.contains("黄金") || text.contains("买金") || text.contains("卖金")
                || text.contains("购金") || text.contains("积存金") || text.contains("浙商黄金");
    }

    private void updateGoldPoolCheckVisibility() {
        if (syncGoldPoolCheck == null || accountSpinner == null) return;
        boolean isEditingConvertible = editingTransaction != null
                && ("expense".equals(editingTransaction.type) || "income".equals(editingTransaction.type));
        if ((editingTransaction != null && !isEditingConvertible) || isTransferSelected() || typeSpinner.getSelectedItemPosition() == 3) {
            syncGoldPoolCheck.setVisibility(View.GONE);
            return;
        }
        String selectedAccount = String.valueOf(accountSpinner.getSelectedItem());
        boolean isZheshang = "浙商银行".equals(selectedAccount);
        syncGoldPoolCheck.setVisibility(isZheshang ? View.VISIBLE : View.GONE);
        if (!goldCheckInitialized && isZheshang) {
            syncGoldPoolCheck.setChecked(false);
        }
    }

    private void fillFromTransaction(Transaction transaction) {
        amountInput.setText(PaymentParser.formatMoney(transaction.amountCents));
        boolean transfer = "transfer".equals(transaction.type);
        boolean refund = "refund".equals(transaction.type);
        boolean income = "income".equals(transaction.type);
        desiredCategory = transaction.category == null ? "" : transaction.category;
        String catType = refund ? "refund" : (income ? "income" : "expense");
        setCategoryOptions(catType, desiredCategory);
        typeSpinner.setSelection(transfer ? 2 : (refund ? 3 : (income ? 1 : 0)));
        sourceInput.setText(transaction.sourceApp == null ? "" : transaction.sourceApp);
        merchantInput.setText(transaction.merchant == null ? "" : transaction.merchant);
        noteInput.setText(transaction.note == null ? "" : transaction.note);
        ensureSpinnerContains(accountSpinner, transaction.accountName);
        selectSpinner(accountSpinner, transaction.accountName);
        if (transfer) {
            String target = (transaction.targetAccountName != null && !transaction.targetAccountName.isEmpty())
                    ? transaction.targetAccountName : transaction.merchant;
            ensureSpinnerContains(targetAccountSpinner, target);
            selectSpinner(targetAccountSpinner, target);
            targetAutoPicked = true;
            boolean lockedGold = store.isGoldTradeTransaction(transaction.id)
                    || TransactionStore.isDerivedInvestmentAccount(transaction.accountName)
                    || TransactionStore.isDerivedInvestmentAccount(target);
            typeSpinner.setEnabled(false);
            accountSpinner.setEnabled(!lockedGold);
            targetAccountSpinner.setEnabled(!lockedGold);
            categorySpinner.setEnabled(false);
        } else if (refund) {
            selectSpinner(categorySpinner, desiredCategory);
            typeSpinner.setEnabled(false);
        } else if ("adjustment".equals(transaction.type)) {
            selectSpinner(categorySpinner, desiredCategory);
            typeSpinner.setEnabled(false);
            accountSpinner.setEnabled(false);
            categorySpinner.setEnabled(false);
            amountInput.setEnabled(false);
            deleteButton.setVisibility(View.GONE);
        } else {
            selectSpinner(categorySpinner, desiredCategory);
        }
        updateTransferUiVisibility();
        updateGoldPoolCheckVisibility();
    }

    private void ensureSpinnerContains(Spinner spinner, String value) {
        if (spinner == null || value == null || value.trim().isEmpty()) return;
        for (int i = 0; i < spinner.getCount(); i++) {
            if (value.equals(String.valueOf(spinner.getItemAtPosition(i)))) {
                return;
            }
        }
        List<String> items = new ArrayList<>();
        for (int i = 0; i < spinner.getCount(); i++) {
            items.add(String.valueOf(spinner.getItemAtPosition(i)));
        }
        items.add(value);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
    }

    private void save() {
        if (deletedTransaction != null) {
            Toast.makeText(this, "账单已删除，如需恢复请点击撤销", Toast.LENGTH_SHORT).show();
            return;
        }
        Long cents = parseAmount(amountInput.getText().toString());
        if (cents == null || (cents <= 0 && (editingTransaction == null || !"adjustment".equals(editingTransaction.type)))) {
            Toast.makeText(this, "请输入正确金额（最多两位小数）", Toast.LENGTH_SHORT).show();
            return;
        }

        String selectedAccount = String.valueOf(accountSpinner.getSelectedItem());
        int typePos = typeSpinner.getSelectedItemPosition();
        String selectedType = typePos == 2 ? "transfer"
                : (typePos == 3 ? "refund" : (typePos == 1 ? "income" : "expense"));
        String sourceApp = sourceInput.getText().toString().trim();
        String note = noteInput.getText().toString().trim();

        if ("transfer".equals(selectedType)) {
            String targetAccount = targetAccountSpinner == null || targetAccountSpinner.getSelectedItem() == null
                    ? "" : String.valueOf(targetAccountSpinner.getSelectedItem());
            if ("未确认账户".equals(selectedAccount) || selectedAccount.isEmpty() || targetAccount.isEmpty()) {
                Toast.makeText(this, "请选择有效的转出和转入账户", Toast.LENGTH_SHORT).show();
                return;
            }
            if (selectedAccount.equals(targetAccount)) {
                Toast.makeText(this, "转出账户和转入账户不能相同", Toast.LENGTH_SHORT).show();
                return;
            }
            String merchantText = merchantInput.getText().toString().trim();
            if (editingTransaction != null && !"transfer".equals(editingTransaction.type)) {
                boolean syncTarget = syncTargetBalanceCheck == null || syncTargetBalanceCheck.isChecked();
                if (store.updateTransactionToTransfer(editingTransaction.id, selectedAccount, targetAccount,
                        cents, sourceApp, merchantText, note, syncTarget)) {
                    NotificationHelper.cancelSmartConfirm(this, editingTransaction);
                    PaymentAccessibilityService.dismissSmartConfirm(editingTransaction.id);
                    AutoSaveManager.refreshWidgets(this);
                    Toast.makeText(this, "已转为内部转账（不再计入本月收支）", Toast.LENGTH_SHORT).show();
                    finish();
                } else {
                    Toast.makeText(this, "转换失败，请核对账户选择", Toast.LENGTH_LONG).show();
                }
                return;
            }
            Transaction transferTx = new Transaction();
            transferTx.id = editingTransaction == null ? 0 : editingTransaction.id;
            transferTx.type = "transfer";
            transferTx.accountName = selectedAccount;
            transferTx.targetAccountName = targetAccount;
            transferTx.category = (editingTransaction != null && editingTransaction.category != null
                    && !editingTransaction.category.isEmpty()) ? editingTransaction.category : "转账";
            boolean isGoldTx = editingTransaction != null && store.isGoldTradeTransaction(editingTransaction.id);
            String transferTag;
            if (isGoldTx && editingTransaction.confirmTag != null && !editingTransaction.confirmTag.isEmpty()) {
                transferTag = editingTransaction.confirmTag;
            } else {
                transferTag = TransactionStore.ALIPAY_BALANCE_ACCOUNT.equals(targetAccount)
                        ? "转入余额宝"
                        : (TransactionStore.ALIPAY_BALANCE_ACCOUNT.equals(selectedAccount) ? "余额宝转出" : "转账");
            }
            transferTx.confirmTag = transferTag;
            transferTx.tags = (isGoldTx && editingTransaction.tags != null && !editingTransaction.tags.isEmpty())
                    ? editingTransaction.tags : transferTag;
            transferTx.amountCents = cents;
            transferTx.sourceApp = sourceApp.isEmpty() ? "手动" : sourceApp;
            transferTx.merchant = merchantText.isEmpty() ? targetAccount : merchantText;
            transferTx.note = note;
            transferTx.rawText = editingTransaction == null ? getIntent().getStringExtra(EXTRA_RAW_TEXT) : editingTransaction.rawText;
            transferTx.notificationKey = editingTransaction == null ? getIntent().getStringExtra(EXTRA_NOTIFICATION_KEY) : editingTransaction.notificationKey;
            transferTx.bookId = editingTransaction == null ? 1 : editingTransaction.bookId;
            transferTx.reimbursement = editingTransaction != null && editingTransaction.reimbursement;
            transferTx.refundOriginalId = editingTransaction == null ? 0 : editingTransaction.refundOriginalId;
            transferTx.occurredAt = editingTransaction == null
                    ? getIntent().getLongExtra(EXTRA_OCCURRED_AT, System.currentTimeMillis())
                    : editingTransaction.occurredAt;
            transferTx.createdAt = System.currentTimeMillis();
            transferTx.confirmStatus = Transaction.CONFIRM_CONFIRMED;
            transferTx.confirmedAt = transferTx.createdAt;
            if (editingTransaction != null) {
                if (store.update(transferTx)) {
                    NotificationHelper.cancelSmartConfirm(this, editingTransaction);
                    PaymentAccessibilityService.dismissSmartConfirm(editingTransaction.id);
                    AutoSaveManager.refreshWidgets(this);
                    Toast.makeText(this, isGoldTx ? "已修改黄金交易，持仓与平仓收益已重算" : "已修改内部转账，余额已同步", Toast.LENGTH_SHORT).show();
                    finish();
                } else {
                    String err = store.isPreRebaseGoldTrade(editingTransaction.id)
                            ? "该笔黄金交易早于手动重置的持仓基线，不可修改金额，请通过「单笔持仓明细」调整"
                            : "修改失败（若为卖金账单，请核对黄金持仓克重是否足够）";
                    Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                }
            } else {
                long result = store.insert(transferTx);
                if (result == -1) {
                    Toast.makeText(this, "这条通知已经保存过了", Toast.LENGTH_SHORT).show();
                } else {
                    store.logAutoRecord("saved", transferTx.sourceApp, transferTx.rawText,
                            "已保存内部转账（不计收支）：" + selectedAccount + " -> " + targetAccount,
                            transferTx.amountCents, result, selectedAccount, "");
                    AutoSaveManager.refreshWidgets(this);
                    Toast.makeText(this, "已记为内部转账（不计入本月收支）", Toast.LENGTH_SHORT).show();
                }
                finish();
            }
            return;
        }

        if (syncGoldPoolCheck != null
                && syncGoldPoolCheck.getVisibility() == View.VISIBLE
                && syncGoldPoolCheck.isChecked()
                && "浙商银行".equals(selectedAccount)) {
            boolean isBuy = "expense".equals(selectedType);
            if (editingTransaction != null) {
                double explicitGrams = AutoSaveManager.extractExplicitGoldGrams(note);
                TransactionStore.GoldTradeResult res = store.convertTransactionToGoldTrade(
                        editingTransaction.id, isBuy, explicitGrams, 0L);
                if (!res.success) {
                    Toast.makeText(this, res.errorMessage, Toast.LENGTH_LONG).show();
                    return;
                }
                NotificationHelper.cancelSmartConfirm(this, editingTransaction);
                PaymentAccessibilityService.dismissSmartConfirm(editingTransaction.id);
                AutoSaveManager.refreshWidgets(this);
                String gramLabel = TransactionStore.formatGrams(res.grams);
                String profitMsg = (!isBuy && res.realizedProfitCents != 0L)
                        ? (" · 收益 " + (res.realizedProfitCents >= 0 ? "+" : "-")
                        + "¥" + PaymentParser.formatMoney(Math.abs(res.realizedProfitCents)) + " 已计入收入")
                        : (isBuy ? "（不计入支出）" : "");
                Toast.makeText(this, "已转为" + (isBuy ? "买金 " : "卖金 ") + gramLabel + profitMsg, Toast.LENGTH_LONG).show();
                finish();
                return;
            }
            long occurredAt = getIntent().getLongExtra(EXTRA_OCCURRED_AT, System.currentTimeMillis());
            String rawText = getIntent().getStringExtra(EXTRA_RAW_TEXT);
            String notifKey = getIntent().getStringExtra(EXTRA_NOTIFICATION_KEY);
            String dedupeKey = getIntent().getStringExtra(EXTRA_DEDUPE_KEY);
            String combinedText = (note.length() > 0 ? note : "") + " " + (rawText == null ? "" : rawText);
            double explicitGrams = AutoSaveManager.extractExplicitGoldGrams(combinedText);
            TransactionStore.GoldTradeResult res = store.applyGoldTradeTransaction(
                    "浙商银行", isBuy, cents, explicitGrams,
                    "手动确认",
                    note.length() > 0 ? note : rawText,
                    notifKey, occurredAt, dedupeKey == null ? "" : dedupeKey);
            if (!res.success) {
                Toast.makeText(this, res.errorMessage + "（可取消勾选黄金联动后按普通账单保存）", Toast.LENGTH_LONG).show();
                return;
            }
            String gramLabel = TransactionStore.formatGrams(res.grams);
            String profitMsg = (!isBuy && res.realizedProfitCents != 0L)
                    ? ("，收益 " + (res.realizedProfitCents >= 0 ? "+" : "-")
                    + "¥" + PaymentParser.formatMoney(Math.abs(res.realizedProfitCents)) + " 已计入收入")
                    : (isBuy ? "（资产转换，不计支出）" : "");
            store.logAutoRecord(res.duplicate ? "duplicate" : "saved",
                    sourceApp.length() > 0 ? sourceApp : "浙商银行",
                    note.length() > 0 ? note : rawText,
                    (res.duplicate ? "已合并黄金交易 " : (isBuy ? "手动确认买金 " : "手动确认卖金 ")) + gramLabel + profitMsg,
                    cents, res.transactionId, "浙商银行", dedupeKey == null ? "" : dedupeKey);
            AutoSaveManager.refreshWidgets(this);
            Toast.makeText(this, res.duplicate
                    ? "已合并同笔黄金交易，未重复扣款"
                    : "已同步浙商银行与黄金交易池（" + (isBuy ? "+" : "-") + gramLabel + "）" + profitMsg, Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        Transaction transaction = new Transaction();
        transaction.id = editingTransaction == null ? 0 : editingTransaction.id;
        if (editingTransaction != null && "transfer".equals(editingTransaction.type)) {
            transaction.type = "transfer";
            transaction.accountName = editingTransaction.accountName;
            transaction.targetAccountName = editingTransaction.targetAccountName;
            transaction.category = editingTransaction.category;
            transaction.amountCents = cents;
        } else if (editingTransaction != null && "adjustment".equals(editingTransaction.type)) {
            transaction.type = "adjustment";
            transaction.accountName = editingTransaction.accountName;
            transaction.category = editingTransaction.category;
            transaction.amountCents = editingTransaction.amountCents;
        } else if (editingTransaction != null && "refund".equals(editingTransaction.type)) {
            transaction.type = "refund";
            transaction.accountName = selectedAccount;
            transaction.category = String.valueOf(categorySpinner.getSelectedItem());
            transaction.amountCents = cents;
        } else {
            transaction.type = selectedType;
            transaction.accountName = selectedAccount;
            transaction.category = String.valueOf(categorySpinner.getSelectedItem());
            transaction.amountCents = cents;
        }
        transaction.sourceApp = sourceApp;
        transaction.merchant = merchantInput.getText().toString().trim();
        transaction.note = note;
        transaction.rawText = editingTransaction == null ? getIntent().getStringExtra(EXTRA_RAW_TEXT) : editingTransaction.rawText;
        transaction.notificationKey = editingTransaction == null ? getIntent().getStringExtra(EXTRA_NOTIFICATION_KEY) : editingTransaction.notificationKey;
        transaction.occurredAt = editingTransaction == null
                ? getIntent().getLongExtra(EXTRA_OCCURRED_AT, System.currentTimeMillis())
                : editingTransaction.occurredAt;
        long now = System.currentTimeMillis();
        transaction.createdAt = editingTransaction == null ? now : editingTransaction.createdAt;
        transaction.confirmStatus = Transaction.CONFIRM_CONFIRMED;
        transaction.confirmedAt = now;
        if (editingTransaction != null) {
            transaction.bookId = editingTransaction.bookId;
            transaction.reimbursement = editingTransaction.reimbursement;
            transaction.refundOriginalId = editingTransaction.refundOriginalId;
            String oldCat = editingTransaction.category == null ? "" : editingTransaction.category;
            String newCat = transaction.category == null ? "" : transaction.category;
            String oldTag = editingTransaction.confirmTag == null ? "" : editingTransaction.confirmTag;
            if ("refund".equals(transaction.type)) {
                transaction.confirmTag = "退款";
                transaction.tags = (editingTransaction.tags != null && !editingTransaction.tags.isEmpty())
                        ? editingTransaction.tags : "退款";
            } else if (!newCat.equals(oldCat)) {
                transaction.confirmTag = newCat;
                transaction.tags = (editingTransaction.tags == null || editingTransaction.tags.isEmpty()
                        || editingTransaction.tags.equals(oldTag)) ? newCat : editingTransaction.tags;
            } else {
                transaction.confirmTag = oldTag.isEmpty() ? newCat : oldTag;
                transaction.tags = editingTransaction.tags == null ? transaction.confirmTag : editingTransaction.tags;
            }
        } else {
            transaction.confirmTag = "refund".equals(transaction.type) ? "退款" : transaction.category;
            transaction.tags = transaction.confirmTag;
        }

        if (editingTransaction != null) {
            if (store.update(transaction)) {
                NotificationHelper.cancelSmartConfirm(this, editingTransaction);
                PaymentAccessibilityService.dismissSmartConfirm(editingTransaction.id);
                store.learnFromEdit(transaction);
                if ("expense".equals(transaction.type)) {
                    AutoSaveManager.checkBudgetAlerts(this, store, transaction);
                }
                AutoSaveManager.refreshWidgets(this);
                Toast.makeText(this, "已修改，账户余额与关联持仓已同步", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "修改失败（若为卖金账单，请核对黄金持仓克重是否足够）", Toast.LENGTH_LONG).show();
                return;
            }
        } else {
            long result = store.insert(transaction);
            if (result == -1) {
                Toast.makeText(this, "这条通知已经保存过了", Toast.LENGTH_SHORT).show();
            } else {
                transaction.id = result;
                store.logAutoRecord("saved", transaction.sourceApp, transaction.rawText,
                        "已保存：" + transaction.category + " / " + transaction.accountName,
                        transaction.amountCents, result, transaction.accountName, "");
                if ("expense".equals(transaction.type)) {
                    AutoSaveManager.checkBudgetAlerts(this, store, transaction);
                }
                AutoSaveManager.refreshWidgets(this);
                Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show();
            }
        }
        finish();
    }

    private void selectSpinner(Spinner spinner, String value) {
        if (spinner == null || value == null) return;
        for (int i = 0; i < spinner.getCount(); i++) {
            if (value.equals(String.valueOf(spinner.getItemAtPosition(i)))) {
                spinner.setSelection(i);
                return;
            }
        }
    }

    private void setCategoryOptions(String type, String preferred) {
        currentCategoryType = type;
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, categoryValues(type, preferred));
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        categorySpinner.setAdapter(adapter);
        if (preferred != null && preferred.length() > 0) {
            selectSpinner(categorySpinner, preferred);
        }
    }

    private String[] categoryValues(String type, String extraIfMissing) {
        String queryType = "income".equals(type) ? "income" : "expense";
        List<String> values = new ArrayList<>(store.categoryNames(queryType));
        if (values.isEmpty()) {
            String[] defaults = "income".equals(queryType)
                    ? new String[]{"工资", "生活费", "收红包", "外快", "股票基金", TransactionStore.GOLD_PROFIT_CATEGORY, "其它"}
                    : new String[]{"三餐", "零食", "衣服", "交通", "旅行", "日用品", "医疗", "娱乐", "其它"};
            for (String item : defaults) {
                values.add(item);
            }
        }
        if ("refund".equals(type) && !values.contains("退款")) {
            values.add("退款");
        }
        if (extraIfMissing != null && extraIfMissing.length() > 0 && !values.contains(extraIfMissing)) {
            values.add(extraIfMissing);
        }
        return values.toArray(new String[0]);
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this)
                .setTitle("确认删除")
                .setMessage("删除后账户余额会恢复，可以撤销。")
                .setPositiveButton("删除", (dialog, which) -> performDelete())
                .setNegativeButton("取消", null)
                .show();
    }

    private void performDelete() {
        if (editingTransaction == null) return;
        if (store.isPreRebaseGoldTrade(editingTransaction.id)) {
            Toast.makeText(this, "该笔黄金交易早于手动重置的持仓基线，不可直接删除，请通过「单笔持仓明细」调整", Toast.LENGTH_LONG).show();
            return;
        }
        deletedTransaction = store.delete(editingTransaction.id);
        if (deletedTransaction == null) {
            Toast.makeText(this, "删除失败", Toast.LENGTH_SHORT).show();
            return;
        }
        NotificationHelper.cancelSmartConfirm(this, editingTransaction);
        PaymentAccessibilityService.dismissSmartConfirm(editingTransaction.id);
        AutoSaveManager.refreshWidgets(this);
        saveButton.setEnabled(false);
        saveButton.setAlpha(0.5f);
        deleteButton.setVisibility(View.GONE);
        undoBar.setVisibility(View.VISIBLE);
        Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show();
        if (undoRunnable != null) undoHandler.removeCallbacks(undoRunnable);
        undoRunnable = () -> {
            if (!isFinishing() && !isDestroyed()) {
                finish();
            }
        };
        undoHandler.postDelayed(undoRunnable, 5000);
    }

    private void undoDelete() {
        if (deletedTransaction == null) return;
        long newId = store.reInsert(deletedTransaction);
        if (newId != -1) {
            editingTransaction = store.transactionById(newId);
            deletedTransaction = null;
            AutoSaveManager.refreshWidgets(this);
            saveButton.setEnabled(true);
            saveButton.setAlpha(1.0f);
            undoBar.setVisibility(View.GONE);
            deleteButton.setVisibility(View.VISIBLE);
            if (undoRunnable != null) {
                undoHandler.removeCallbacks(undoRunnable);
                undoRunnable = null;
            }
            Toast.makeText(this, "已撤销", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "撤销失败", Toast.LENGTH_SHORT).show();
        }
    }

    private Long parseAmount(String value) {
        return TransactionStore.parseYuanToCents(value);
    }
}
