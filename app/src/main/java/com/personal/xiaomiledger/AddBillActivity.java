package com.personal.xiaomiledger;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class AddBillActivity extends Activity {
    static final String EXTRA_OCCURRED_AT = "occurred_at";
    private static final String STATE_TYPE = "state_type";
    private static final String STATE_CATEGORY = "state_category";
    private static final String STATE_AMOUNT = "state_amount";
    private static final String STATE_NOTE = "state_note";
    private static final String STATE_DATE = "state_date";
    private static final String STATE_ACCOUNT = "state_account";
    private static final String STATE_FROM_ACCOUNT = "state_from_account";
    private static final String STATE_TO_ACCOUNT = "state_to_account";

    private TransactionStore store;
    private LinearLayout root;
    private ScrollView categoryScroll;
    private LinearLayout categoryArea;
    private ScrollView transferScroll;
    private LinearLayout transferArea;
    private TextView amountView;
    private EditText noteInput;
    private Spinner accountSpinner;
    private TextView dateChip;
    private Spinner fromSpinner;
    private Spinner toSpinner;
    private Button saveKeyButton;
    private String type = "expense";
    private String category = "三餐";
    private String purposeTag = "";
    private TextView purposeButton;
    private String amountText = "0";
    private long selectedDateMillis = 0L;
    private String savedAccountName = "";
    private String savedFromAccount = "";
    private String savedToAccount = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applyBackground(this);
        store = new TransactionStore(this);
        String initialMode = getIntent().getStringExtra("mode");
        if ("income".equals(initialMode) || "transfer".equals(initialMode) || "expense".equals(initialMode)) {
            type = initialMode;
            category = defaultCategory(type);
        }
        long intentDate = getIntent().getLongExtra(EXTRA_OCCURRED_AT, 0L);
        if (intentDate > 0L) {
            selectedDateMillis = intentDate;
        }
        if (savedInstanceState != null) {
            type = savedInstanceState.getString(STATE_TYPE, type);
            category = savedInstanceState.getString(STATE_CATEGORY, category);
            purposeTag = savedInstanceState.getString("purpose_tag", "");
            amountText = savedInstanceState.getString(STATE_AMOUNT, "0");
            selectedDateMillis = savedInstanceState.getLong(STATE_DATE, selectedDateMillis);
            savedAccountName = savedInstanceState.getString(STATE_ACCOUNT, "");
            savedFromAccount = savedInstanceState.getString(STATE_FROM_ACCOUNT, "");
            savedToAccount = savedInstanceState.getString(STATE_TO_ACCOUNT, "");
        }
        buildUi();
        if (savedInstanceState != null) {
            String savedNote = savedInstanceState.getString(STATE_NOTE, "");
            if (savedNote != null && savedNote.length() > 0) {
                noteInput.setText(savedNote);
            }
            selectSpinnerValue(accountSpinner, savedAccountName);
        } else {
            pickDefaultManualAccount();
        }
        renderMode();
    }

    private void pickDefaultManualAccount() {
        if (accountSpinner == null || accountSpinner.getCount() <= 1) return;
        String lastUsed = PrefsManager.getLastManualAccount(this);
        if (!lastUsed.isEmpty()) {
            for (int i = 0; i < accountSpinner.getCount(); i++) {
                if (lastUsed.equals(String.valueOf(accountSpinner.getItemAtPosition(i)))) {
                    accountSpinner.setSelection(i);
                    return;
                }
            }
        }
        String[] preferred = {"微信零钱", "支付宝余额", "中国银行", "招商银行"};
        for (String p : preferred) {
            for (int i = 0; i < accountSpinner.getCount(); i++) {
                if (p.equals(String.valueOf(accountSpinner.getItemAtPosition(i)))) {
                    accountSpinner.setSelection(i);
                    return;
                }
            }
        }
        // 默认选中第一个真实资金账户（跳过 index 0「未确认账户」），避免资产余额漏扣
        accountSpinner.setSelection(1);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_TYPE, type);
        outState.putString(STATE_CATEGORY, category);
        outState.putString("purpose_tag", purposeTag);
        outState.putString(STATE_AMOUNT, amountText);
        outState.putString(STATE_NOTE, noteInput == null ? "" : noteInput.getText().toString());
        outState.putLong(STATE_DATE, selectedDateMillis);
        if (accountSpinner != null && accountSpinner.getSelectedItem() != null) {
            outState.putString(STATE_ACCOUNT, String.valueOf(accountSpinner.getSelectedItem()));
        }
        if (fromSpinner != null && fromSpinner.getSelectedItem() != null) {
            outState.putString(STATE_FROM_ACCOUNT, String.valueOf(fromSpinner.getSelectedItem()));
        }
        if (toSpinner != null && toSpinner.getSelectedItem() != null) {
            outState.putString(STATE_TO_ACCOUNT, String.valueOf(toSpinner.getSelectedItem()));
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
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.pageBgColor(this));
        setContentView(root);

        // ── top bar ──
        LinearLayout top = Ui.row(this);
        top.setBackgroundColor(Color.WHITE);
        top.setPadding(Ui.dp(this, 12), Ui.statusBarHeight(this) + Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 8));
        top.setElevation(Ui.dp(this, 1));

        TextView close = Ui.text(this, "×", 32, Ui.MUTED, Typeface.NORMAL);
        close.setGravity(Gravity.CENTER);
        close.setOnClickListener(v -> finish());
        top.addView(close, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));

        top.addView(tab("支出", "expense"), new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1));
        top.addView(tab("收入", "income"), new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1));
        top.addView(tab("转账", "transfer"), new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1));

        root.addView(top);

        // ── scrollable category / transfer areas ──
        categoryScroll = new ScrollView(this);
        categoryScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        categoryArea = new LinearLayout(this);
        categoryArea.setOrientation(LinearLayout.VERTICAL);
        categoryArea.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        categoryScroll.addView(categoryArea);
        root.addView(categoryScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        transferScroll = new ScrollView(this);
        transferScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        transferArea = new LinearLayout(this);
        transferArea.setOrientation(LinearLayout.VERTICAL);
        transferArea.setPadding(Ui.dp(this, 18), Ui.dp(this, 24), Ui.dp(this, 18), Ui.dp(this, 16));
        transferScroll.addView(transferArea);
        root.addView(transferScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // ── bottom panel ──
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setBackgroundColor(Color.WHITE);
        bottom.setPadding(Ui.dp(this, 18), Ui.dp(this, 10), Ui.dp(this, 18), Ui.dp(this, 12));
        Ui.applyBottomNavInset(bottom, 12);
        bottom.setElevation(Ui.dp(this, 4));
        root.addView(bottom);

        purposeButton = Ui.text(this, "", 13, Ui.ACCENT_DARK, Typeface.BOLD);
        purposeButton.setGravity(Gravity.CENTER);
        purposeButton.setBackground(Ui.bg(this, Ui.ACCENT_SOFT, 10));
        bottom.addView(purposeButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 40)));

        // amount + note row
        LinearLayout amountRow = Ui.row(this);
        noteInput = new EditText(this);
        noteInput.setHint("备注...");
        noteInput.setSingleLine(true);
        noteInput.setTextSize(16);
        noteInput.setTextColor(Ui.INK);
        noteInput.setHintTextColor(Ui.MUTED);
        noteInput.setBackgroundColor(Color.TRANSPARENT);
        amountRow.addView(noteInput, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1));

        amountView = Ui.text(this, "0.00", 28, Ui.WARNING, Typeface.BOLD);
        amountView.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        amountRow.addView(amountView);
        bottom.addView(amountRow);

        // chips row
        LinearLayout chips = Ui.row(this);
        chips.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        accountSpinner = spinner(store.cashAccountNames(true));
        chips.addView(accountSpinner, new LinearLayout.LayoutParams(0, Ui.dp(this, 42), 1));
        dateChip = chipBtn("今天");
        dateChip.setOnClickListener(v -> showDatePicker());
        chips.addView(dateChip, new LinearLayout.LayoutParams(0, Ui.dp(this, 42), 1));
        TextView clearChip = chipBtn("清零");
        clearChip.setOnClickListener(v -> {
            amountText = "0";
            noteInput.setText("");
            refreshAmount();
        });
        chips.addView(clearChip, new LinearLayout.LayoutParams(0, Ui.dp(this, 42), 1));
        bottom.addView(chips);
        refreshDateChip();

        // keypad
        GridLayout keypad = new GridLayout(this);
        keypad.setColumnCount(4);
        keypad.setRowCount(4);
        String[] keys = {"1", "2", "3", "⌫", "4", "5", "6", "再记", "7", "8", "9", ".", "保存", "0", "00", "+"};
        for (String key : keys) {
            keypad.addView(keyButton(key));
        }
        bottom.addView(keypad);
    }

    private TextView tab(String label, String value) {
        TextView tab = Ui.text(this, label, 18, Ui.MUTED, Typeface.NORMAL);
        tab.setGravity(Gravity.CENTER);
        tab.setOnClickListener(v -> {
            type = value;
            category = defaultCategory(type);
            purposeTag = "";
            renderMode();
        });
        return tab;
    }

    private void renderMode() {
        refreshTabs(root);
        int color = "income".equals(type) ? Ui.SUCCESS : ("transfer".equals(type) ? Ui.TRANSFER : Ui.WARNING);
        amountView.setTextColor(color);
        if (saveKeyButton != null) applySaveColor(saveKeyButton);
        boolean isTransfer = "transfer".equals(type);
        categoryScroll.setVisibility(isTransfer ? View.GONE : View.VISIBLE);
        transferScroll.setVisibility(isTransfer ? View.VISIBLE : View.GONE);
        accountSpinner.setVisibility(isTransfer ? View.GONE : View.VISIBLE);
        if (isTransfer) {
            purposeButton.setVisibility(View.GONE);
            renderTransfer();
        } else {
            renderCategories();
        }
        refreshAmount();
    }

    private void showDatePicker() {
        Calendar cal = Calendar.getInstance();
        if (selectedDateMillis > 0) {
            cal.setTimeInMillis(selectedDateMillis);
        }
        new DatePickerDialog(this, (view, year, month, dayOfMonth) -> {
            Calendar chosen = Calendar.getInstance();
            chosen.set(Calendar.YEAR, year);
            chosen.set(Calendar.MONTH, month);
            chosen.set(Calendar.DAY_OF_MONTH, dayOfMonth);
            selectedDateMillis = chosen.getTimeInMillis();
            refreshDateChip();
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show();
    }

    private void refreshDateChip() {
        if (dateChip == null) return;
        if (selectedDateMillis <= 0) {
            dateChip.setText("今天");
            dateChip.setTextColor(Ui.INK_SUB);
            return;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("M月d日", Locale.CHINA);
        dateChip.setText(fmt.format(new Date(selectedDateMillis)));
        dateChip.setTextColor(Ui.ACCENT);
    }

    private void refreshTabs(ViewGroup parent) {
        LinearLayout top = (LinearLayout) parent.getChildAt(0);
        for (int i = 1; i <= 3; i++) {
            TextView tab = (TextView) top.getChildAt(i);
            String value = i == 1 ? "expense" : (i == 2 ? "income" : "transfer");
            boolean active = value.equals(type);
            tab.setTextColor(active ? Ui.INK : Ui.MUTED);
            tab.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    private void renderCategories() {
        categoryArea.removeAllViews();
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(5);
        PurposeCatalog catalog = store.catalog(type);
        List<String> categories = catalog.categories;
        if (!categories.contains(category)) {
            category = categories.isEmpty() ? "其它" : categories.get(0);
        }
        for (String item : categories) {
            grid.addView(categoryCell(item));
        }
        categoryArea.addView(grid);
        List<String> tags = catalog.tags(category);
        if (!tags.contains(purposeTag)) purposeTag = category;
        purposeButton.setVisibility(tags.size() > 1 ? View.VISIBLE : View.GONE);
        purposeButton.setText(getString(R.string.detail_choice, purposeTag));
        purposeButton.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setTitle(category + " · 选择细用途")
                .setItems(tags.toArray(new String[0]), (dialog, which) -> {
                    purposeTag = tags.get(which);
                    purposeButton.setText(getString(R.string.detail_choice, purposeTag));
                }).setNegativeButton("取消", null).show());
    }

    private LinearLayout categoryCell(String name) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 8));
        cell.setOnClickListener(v -> {
            category = name;
            renderCategories();
        });

        boolean selected = name.equals(category);
        int accent = "income".equals(type) ? Ui.SUCCESS : ("transfer".equals(type) ? Ui.TRANSFER : Ui.WARNING);
        int selColor = selected ? accent : Ui.MUTED;
        int selBg = selected ? Color.argb(30, Color.red(accent), Color.green(accent), Color.blue(accent)) : Color.TRANSPARENT;

        TextView icon = Ui.text(this, iconFor(name), 22, selColor, Typeface.BOLD);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(Ui.bg(this, selBg, 10));
        cell.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));

        TextView label = Ui.text(this, name, 12, selected ? accent : Ui.INK, selected ? Typeface.BOLD : Typeface.NORMAL);
        label.setGravity(Gravity.CENTER);
        label.setSingleLine(true);
        cell.addView(label);

        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = (getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 28)) / 5;
        lp.height = Ui.dp(this, 78);
        cell.setLayoutParams(lp);
        return cell;
    }

    private void renderTransfer() {
        if (fromSpinner != null && fromSpinner.getSelectedItem() != null) {
            savedFromAccount = String.valueOf(fromSpinner.getSelectedItem());
        }
        if (toSpinner != null && toSpinner.getSelectedItem() != null) {
            savedToAccount = String.valueOf(toSpinner.getSelectedItem());
        }
        transferArea.removeAllViews();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.strokeBg(this, Color.WHITE, 12, Ui.LINE));
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        List<String> names = store.cashAccountNames(false);
        fromSpinner = spinner(names);
        toSpinner = spinner(names);
        if (names.size() >= 2) {
            toSpinner.setSelection(1);
        }
        selectSpinnerValue(fromSpinner, savedFromAccount);
        selectSpinnerValue(toSpinner, savedToAccount);
        box.addView(labelWithSpinner("转出账户", fromSpinner));
        box.addView(Ui.line(this));
        box.addView(labelWithSpinner("转入账户", toSpinner));
        transferArea.addView(box);
    }

    private void selectSpinnerValue(Spinner spinner, String value) {
        if (spinner == null || value == null || value.isEmpty()) return;
        for (int i = 0; i < spinner.getCount(); i++) {
            if (value.equals(String.valueOf(spinner.getItemAtPosition(i)))) {
                spinner.setSelection(i);
                return;
            }
        }
    }

    private LinearLayout labelWithSpinner(String label, Spinner spinner) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        row.addView(Ui.text(this, label, 16, Ui.MUTED, Typeface.NORMAL), new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1));
        row.addView(spinner, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1));
        return row;
    }

    private Spinner spinner(List<String> values) {
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setBackground(Ui.bg(this, Color.WHITE, 999));
        return spinner;
    }

    private TextView chipBtn(String label) {
        TextView chip = Ui.text(this, label, 14, Ui.MUTED, Typeface.NORMAL);
        chip.setGravity(Gravity.CENTER);
        chip.setBackground(Ui.bg(this, Ui.CHIP_BG, 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 42), 1);
        lp.setMargins(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        chip.setLayoutParams(lp);
        return chip;
    }

    private Button keyButton(String key) {
        Button button = new Button(this);
        button.setText(key);
        button.setTextSize(20);
        button.setTextColor(Ui.INK);
        button.setAllCaps(false);

        if ("保存".equals(key)) {
            saveKeyButton = button;
            applySaveColor(button);
        } else if ("⌫".equals(key) || "再记".equals(key)) {
            button.setTextColor(Ui.MUTED);
            button.setBackground(Ui.bg(this, Ui.CHIP_BG, 10));
        } else {
            button.setBackground(Ui.bg(this, Color.WHITE, 10));
        }
        button.setOnClickListener(v -> handleKey(key));

        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        int cols = 4;
        int margin = Ui.dp(this, 3);
        lp.width = (getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 36)) / cols - margin * 2;
        lp.height = Ui.dp(this, 54);
        lp.setMargins(margin, margin, margin, margin);
        button.setLayoutParams(lp);
        return button;
    }

    private void applySaveColor(Button button) {
        int color = "income".equals(type) ? Ui.SUCCESS : ("transfer".equals(type) ? Ui.TRANSFER : Ui.WARNING);
        button.setTextColor(Color.WHITE);
        button.setBackground(Ui.bg(this, color, 10));
    }

    private String defaultCategory(String mode) {
        if ("transfer".equals(mode)) return "转账";
        List<String> values = store.categoryNames(mode);
        if (!values.isEmpty()) return values.get(0);
        return "income".equals(mode) ? "工资" : "三餐";
    }

    private void handleKey(String key) {
        if ("保存".equals(key)) {
            save(true);
        } else if ("再记".equals(key)) {
            save(false);
        } else if ("⌫".equals(key)) {
            amountText = amountText.length() <= 1 ? "0" : amountText.substring(0, amountText.length() - 1);
            refreshAmount();
        } else if ("+".equals(key)) {
            if (amountText.endsWith("+") || amountText.endsWith(".")) {
                return;
            }
            if (amountText.contains("+")) {
                Long sum = evaluateAmountCents(amountText);
                if (sum != null && sum > 0) {
                    amountText = formatInputCents(sum) + "+";
                }
            } else if (!"0".equals(amountText)) {
                amountText += "+";
            }
            refreshAmount();
        } else {
            int plusIdx = amountText.lastIndexOf('+');
            String prefix = plusIdx >= 0 ? amountText.substring(0, plusIdx + 1) : "";
            String current = plusIdx >= 0 ? amountText.substring(plusIdx + 1) : amountText;

            if (".".equals(key)) {
                if (current.contains(".")) return;
                current = current.isEmpty() ? "0." : current + ".";
            } else if ("00".equals(key)) {
                if (current.isEmpty() || "0".equals(current)) return;
                if (current.contains(".")) {
                    int dec = current.length() - current.indexOf('.') - 1;
                    if (dec >= 2) return;
                    current += dec == 1 ? "0" : "00";
                } else {
                    if (current.length() + 2 > 10) return;
                    current += "00";
                }
            } else {
                if (current.contains(".")) {
                    int dec = current.length() - current.indexOf('.') - 1;
                    if (dec >= 2) return;
                    current += key;
                } else if ("0".equals(current)) {
                    current = key;
                } else {
                    if (current.length() >= 10) return;
                    current += key;
                }
            }
            amountText = prefix + current;
            refreshAmount();
        }
    }

    private String formatInputCents(long cents) {
        if (cents % 100 == 0) {
            return String.valueOf(cents / 100);
        }
        return PaymentParser.formatMoney(cents);
    }

    private void refreshAmount() {
        amountView.setText(amountText.contains(".") || amountText.contains("+") ? amountText : amountText + ".00");
    }

    private void save(boolean finishAfterSave) {
        Long cents = evaluateAmountCents(amountText);
        if (cents == null || cents <= 0) {
            Toast.makeText(this, "请输入正确金额", Toast.LENGTH_SHORT).show();
            return;
        }
        String note = noteInput.getText().toString().trim();
        long occurredAt = selectedDateMillis > 0 ? selectedDateMillis : System.currentTimeMillis();
        long result;
        Transaction savedExpenseTx = null;
        if ("transfer".equals(type)) {
            if (fromSpinner.getSelectedItem() == null || toSpinner.getSelectedItem() == null) {
                Toast.makeText(this, "请先添加至少两个资金账户", Toast.LENGTH_SHORT).show();
                return;
            }
            String from = String.valueOf(fromSpinner.getSelectedItem());
            String to = String.valueOf(toSpinner.getSelectedItem());
            if (from.equals(to)) {
                Toast.makeText(this, "转出账户和转入账户不能相同", Toast.LENGTH_SHORT).show();
                return;
            }
            result = store.transfer(from, to, cents, note, occurredAt);
        } else {
            Transaction tx = new Transaction();
            tx.type = type;
            tx.amountCents = cents;
            tx.sourceApp = "手动";
            tx.accountName = accountSpinner.getSelectedItem() == null
                    ? "未确认账户" : String.valueOf(accountSpinner.getSelectedItem());
            new Purpose(category, purposeTag).applyTo(tx, null);
            tx.merchant = "";
            tx.note = note;
            tx.rawText = "";
            tx.notificationKey = TransactionStore.uniqueKey("manual");
            tx.occurredAt = occurredAt;
            tx.createdAt = System.currentTimeMillis();
            result = store.insert(tx);
            if (result != -1) {
                PrefsManager.setLastManualAccount(this, tx.accountName);
                if ("expense".equals(tx.type)) {
                    tx.id = result;
                    savedExpenseTx = tx;
                }
            }
        }
        if (result == -1) {
            Toast.makeText(this, "保存失败，请检查账户", Toast.LENGTH_SHORT).show();
        } else {
            if (savedExpenseTx != null) {
                AutoSaveManager.checkBudgetAlerts(this, store, savedExpenseTx);
            }
            AutoSaveManager.refreshWidgets(this);
            if (finishAfterSave) {
                Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show();
                finish();
            } else {
                amountText = "0";
                noteInput.setText("");
                refreshAmount();
                Toast.makeText(this, "已保存，继续记下一笔", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private Long evaluateAmountCents(String expr) {
        if (expr == null) return null;
        String trimmed = expr.trim();
        if (trimmed.endsWith("+")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        if (trimmed.isEmpty()) return null;
        String[] parts = trimmed.split("\\+");
        long total = 0L;
        for (String part : parts) {
            String clean = part.trim();
            if (clean.endsWith(".")) {
                clean = clean.substring(0, clean.length() - 1);
            }
            Long c = TransactionStore.parseYuanToCents(clean);
            if (c == null || c < 0) return null;
            total += c;
            if (total > 100_000_000_000L) return null;
        }
        return total;
    }

    private String iconFor(String value) {
        if (value == null || value.isEmpty()) return "🗂️";
        String emoji = Ui.categoryEmoji(value);
        return "🏷️".equals(emoji) ? value.substring(0, value.offsetByCodePoints(0, 1)) : emoji;
    }
}
