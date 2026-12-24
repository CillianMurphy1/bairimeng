package com.personal.xiaomiledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/**
 * 钱迹风智能一键确认弹窗（半透明底部抽屉式 Activity）
 * 后台已先将扣费/入账落库，用户一键点选消费用途即可完成分类、标签与习惯学习。
 */
public class QuickConfirmActivity extends Activity {
    static final String EXTRA_TRANSACTION_ID = "transaction_id";
    static final String EXTRA_CONTINUE_QUEUE = "continue_queue";

    private TransactionStore store;
    private Transaction tx;
    private EditText noteInput;
    private CheckBox autoRuleCheck;
    private boolean continueQueue;

    @Override
    protected void onResume() {
        super.onResume();
        if (!continueQueue || tx == null || isFinishing()) return;
        // Editing may have confirmed, converted or deleted this bill. A cancelled edit stays here.
        Transaction current = store.transactionById(tx.id);
        if (current == null || current.confirmStatus != Transaction.CONFIRM_PENDING) {
            cancelNotifications();
            if (!advanceToNextPending()) finish();
        }
    }

    static Intent intentForTransaction(Context context, long transactionId) {
        Intent intent = new Intent(context, QuickConfirmActivity.class);
        intent.putExtra(EXTRA_TRANSACTION_ID, transactionId);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return intent;
    }

    static Intent intentForQueue(Context context, long transactionId) {
        Intent intent = intentForTransaction(context, transactionId);
        intent.putExtra(EXTRA_CONTINUE_QUEUE, true);
        return intent;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new TransactionStore(this);
        loadAndRender(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        loadAndRender(intent);
    }

    @Override
    protected void onDestroy() {
        if (store != null) {
            store.close();
        }
        super.onDestroy();
    }

    private void loadAndRender(Intent intent) {
        continueQueue = intent != null && intent.getBooleanExtra(EXTRA_CONTINUE_QUEUE, false);
        long txId = intent == null ? -1L : intent.getLongExtra(EXTRA_TRANSACTION_ID, -1L);
        if (txId > 0) {
            tx = store.transactionById(txId);
            if (tx == null || tx.confirmStatus == Transaction.CONFIRM_IGNORED) {
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) {
                    nm.cancel((int) (txId & 0x7fffffff));
                    nm.cancel(("smart:" + txId).hashCode());
                }
                if (continueQueue && advanceToNextPending()) return;
                Toast.makeText(this, "该笔账单已处理或已撤回", Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
        } else {
            List<Transaction> pending = store.pendingTransactions(1);
            if (!pending.isEmpty()) {
                tx = pending.get(0);
            } else {
                Toast.makeText(this, "当前没有待确认的账单", Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
        }
        buildUi();
    }

    private boolean advanceToNextPending() {
        List<Transaction> nextList = store.pendingTransactions(1);
        if (!nextList.isEmpty()) {
            tx = nextList.get(0);
            getIntent().putExtra(EXTRA_TRANSACTION_ID, tx.id);
            buildUi();
            return true;
        }
        return false;
    }

    private void buildUi() {
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(Color.TRANSPARENT);
        overlay.setOnClickListener(v -> finish());

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(Ui.topRoundedBg(this, Ui.PANEL, 24));
        sheet.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20), Ui.dp(this, 22));
        Ui.applyBottomNavInset(sheet, 22);
        sheet.setClickable(true);
        sheet.setElevation(Ui.dp(this, 16));

        // 顶部拖拽指示条
        View handle = new View(this);
        handle.setBackground(Ui.bg(this, Ui.BORDER, 999));
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 4));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.setMargins(0, 0, 0, Ui.dp(this, 14));
        sheet.addView(handle, handleLp);

        // 标题行：状态胶囊 + 账户 + 时间
        LinearLayout header = Ui.row(this);
        boolean isIncome = "income".equals(tx.type) || "refund".equals(tx.type);
        int pendingTotal = store.pendingCount();
        String badgeLabel = tx.confirmStatus == Transaction.CONFIRM_PENDING
                ? (pendingTotal > 1 ? "待确认用途 · 剩余 " + pendingTotal + " 笔" : "已自动入账 · 待确认用途")
                : "修改消费用途";
        TextView badge = Ui.chip(this, badgeLabel, Ui.PENDING_AMBER, Ui.PENDING_BG);
        header.addView(badge);
        header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        TextView timeView = Ui.text(this, TransactionStore.formatDateTime(tx.occurredAt), 12, Ui.MUTED, Typeface.NORMAL);
        header.addView(timeView);
        sheet.addView(header);
        sheet.addView(Ui.spacer(this, 14));

        // 金额与账户卡片
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setBackground(Ui.strokeBg(this, Ui.PAPER_LIGHT, 16, Ui.LINE));
        hero.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));

        LinearLayout amountRow = Ui.row(this);
        String sign = isIncome ? "+" : "-";
        int amountColor = isIncome ? Ui.SUCCESS : Ui.WARNING;
        TextView amountTv = Ui.text(this, sign + " ¥" + PaymentParser.formatMoney(tx.amountCents), 30, amountColor, Typeface.BOLD);
        amountRow.addView(amountTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView accountChip = Ui.chip(this, tx.accountName == null ? "账户" : tx.accountName, Ui.ACCENT, Ui.ACCENT_SOFT);
        amountRow.addView(accountChip);
        hero.addView(amountRow);

        String snippet = buildSnippet(tx);
        if (!snippet.isEmpty()) {
            hero.addView(Ui.spacer(this, 8));
            TextView rawTv = Ui.text(this, snippet, 12, Ui.INK_SUB, Typeface.NORMAL);
            rawTv.setMaxLines(2);
            hero.addView(rawTv);
        }
        sheet.addView(hero);
        sheet.addView(Ui.spacer(this, 16));

        addPurposeGrid(sheet);

        // 备注输入行
        noteInput = new EditText(this);
        noteInput.setHint("备注（可选，不影响分类）");
        noteInput.setTextSize(13);
        noteInput.setTextColor(Ui.INK);
        noteInput.setHintTextColor(Ui.MUTED);
        noteInput.setSingleLine(true);
        noteInput.setBackground(Ui.strokeBg(this, Ui.PAPER_LIGHT, 12, Ui.LINE));
        noteInput.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        sheet.addView(noteInput);

        autoRuleCheck = null;
        if (!"refund".equals(tx.type) && SmartPurposePredictor.hasExplicitMerchant(tx.merchant, tx.sourceApp)) {
            sheet.addView(Ui.spacer(this, 8));
            autoRuleCheck = new CheckBox(this);
            autoRuleCheck.setText(getString(R.string.remember_merchant, tx.merchant));
            autoRuleCheck.setTextSize(12);
            autoRuleCheck.setTextColor(Ui.ACCENT_DARK);
            autoRuleCheck.setChecked(false);
            sheet.addView(autoRuleCheck);
        }
        sheet.addView(Ui.spacer(this, 10));

        // 快捷转为内部转账入口（银行卡 <-> 余额宝/其他卡，不计入本月收支）
        if ("expense".equals(tx.type) || "income".equals(tx.type)) {
            TextView transferBtn = Ui.text(this, "🔄 这是内部转账（银行卡 ↔ 余额宝/互转 · 不计入收支）",
                    13, Ui.ACCENT_DARK, Typeface.BOLD);
            transferBtn.setGravity(Gravity.CENTER);
            transferBtn.setBackground(Ui.strokeBg(this, Ui.ACCENT_SOFT, 12, Ui.ACCENT));
            transferBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
            transferBtn.setOnClickListener(v -> showConvertToTransferDialog());
            sheet.addView(transferBtn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            sheet.addView(Ui.spacer(this, 8));

            if ("浙商银行".equals(tx.accountName)) {
                boolean isBuy = "expense".equals(tx.type);
                TextView goldBtn = Ui.text(this,
                        isBuy ? "🪙 这是买金（浙商 → 黄金交易池 · 不计支出）"
                                : "🪙 这是卖金（匹配买入订单 · 利润计入收入）",
                        13, Ui.PENDING_AMBER, Typeface.BOLD);
                goldBtn.setGravity(Gravity.CENTER);
                goldBtn.setBackground(Ui.strokeBg(this, Ui.PENDING_BG, 12, Ui.PENDING_BORDER));
                goldBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
                goldBtn.setOnClickListener(v -> showConvertToGoldDialog(isBuy));
                sheet.addView(goldBtn, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                sheet.addView(Ui.spacer(this, 8));
            }
        }

        // 底部操作栏：忽略(冲回余额) / 修改详情 / 稍后
        LinearLayout actions = Ui.row(this);
        if (tx.confirmStatus == Transaction.CONFIRM_PENDING) {
            TextView ignoreBtn = Ui.text(this, "非消费·撤回", 13, Ui.WARNING, Typeface.BOLD);
            ignoreBtn.setGravity(Gravity.CENTER);
            ignoreBtn.setBackground(Ui.bg(this, Ui.EXPENSE_BG, 12));
            ignoreBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
            ignoreBtn.setOnClickListener(v -> {
                if (store.ignorePendingTransaction(tx.id)) {
                    cancelNotifications();
                    LedgerWidgetProvider.updateAllWidgets(this);
                    Toast.makeText(this, "已撤回该笔记录并恢复账户余额", Toast.LENGTH_SHORT).show();
                }
                if (continueQueue && advanceToNextPending()) return;
                finish();
            });
            actions.addView(ignoreBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            actions.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        }

        TextView editBtn = Ui.text(this, "修改详情", 13, Ui.INK_SUB, Typeface.BOLD);
        editBtn.setGravity(Gravity.CENTER);
        editBtn.setBackground(Ui.bg(this, Ui.CHIP_BG, 12));
        editBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        editBtn.setOnClickListener(v -> {
            startActivity(EditTransactionActivity.intentForTransaction(this, tx.id));
            if (!continueQueue) finish();
        });
        actions.addView(editBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        actions.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));

        TextView laterBtn = Ui.text(this, "稍后处理", 13, Ui.ACCENT, Typeface.BOLD);
        laterBtn.setGravity(Gravity.CENTER);
        laterBtn.setBackground(Ui.bg(this, Ui.ACCENT_SOFT, 12));
        laterBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        laterBtn.setOnClickListener(v -> finish());
        actions.addView(laterBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        sheet.addView(actions);

        ScrollView sheetScroll = new ScrollView(this);
        sheetScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sheetScroll.addView(sheet);

        FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        overlay.addView(sheetScroll, sheetLp);
        setContentView(overlay);
    }

    private void addPurposeGrid(LinearLayout sheet) {
        boolean refund = "refund".equals(tx.type);
        PurposeCatalog catalog = store.catalog(tx.type);
        List<SmartPurposePredictor.PurposeSuggestion> all =
                SmartPurposePredictor.predict(this, store, tx, catalog);
        LinearLayout header = Ui.row(this);
        String heading = refund ? "选择退款冲减的分类" : "income".equals(tx.type) ? "点选本次收入用途" : "点选本次消费用途";
        header.addView(Ui.text(this, heading, 15, Ui.INK, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView more = Ui.text(this, "全部分类  ›", 13, Ui.ACCENT, Typeface.BOLD);
        more.setGravity(Gravity.CENTER);
        more.setOnClickListener(v -> showAll(all));
        header.addView(more, new LinearLayout.LayoutParams(Ui.dp(this, 88), Ui.dp(this, 42)));
        sheet.addView(header);

        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(3);
        List<SmartPurposePredictor.PurposeSuggestion> visible =
                SmartPurposePredictor.quickChoices(all, catalog, refund ? 12 : 11);
        for (SmartPurposePredictor.PurposeSuggestion item : visible) {
            Purpose purpose = new Purpose(item.category, item.tag);
            String hint = !refund && purpose.isDetail() ? "归入「" + purpose.category + "」" : item.reason;
            addTile(grid, item.emoji + " " + item.displayLabel(), hint, item == all.get(0),
                    v -> confirmWith(purpose, false));
        }
        if (!refund) {
            addTile(grid, "＋ 自定义", "保存后可复用", true,
                    v -> PurposeDialog.show(this, catalog, "保存并确认", this::confirmWith));
        }
        sheet.addView(grid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sheet.addView(Ui.spacer(this, 12));
    }

    private void addTile(GridLayout grid, String title, String hint, boolean accent, View.OnClickListener click) {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.VERTICAL);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(Ui.dp(this, 5), Ui.dp(this, 11), Ui.dp(this, 5), Ui.dp(this, 11));
        chip.setBackground(Ui.strokeBg(this, accent ? Ui.ACCENT_SOFT : Ui.PANEL, 14, accent ? Ui.ACCENT : Ui.BORDER));
        Ui.ripple(chip);
        TextView label = Ui.text(this, title, 14, accent ? Ui.ACCENT_DARK : Ui.INK, Typeface.BOLD);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        chip.addView(label);
        chip.addView(Ui.spacer(this, 3));
        TextView reason = Ui.text(this, hint, 10, accent ? Ui.ACCENT : Ui.MUTED, Typeface.NORMAL);
        reason.setSingleLine(true);
        reason.setEllipsize(android.text.TextUtils.TruncateAt.END);
        chip.addView(reason);
        chip.setOnClickListener(click);
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = 0;
        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
        int gap = Ui.dp(this, 4);
        lp.setMargins(gap, gap, gap, gap);
        grid.addView(chip, lp);
    }

    private void showAll(List<SmartPurposePredictor.PurposeSuggestion> all) {
        String[] labels = new String[all.size()];
        for (int i = 0; i < all.size(); i++) {
            SmartPurposePredictor.PurposeSuggestion item = all.get(i);
            labels[i] = item.emoji + "  " + ("refund".equals(tx.type) ? item.category
                    : new Purpose(item.category, item.tag).label());
        }
        new AlertDialog.Builder(this).setTitle("选择分类与用途").setItems(labels, (dialog, i) -> {
            SmartPurposePredictor.PurposeSuggestion item = all.get(i);
            confirmWith(new Purpose(item.category, item.tag), false);
        }).setNegativeButton("取消", null).show();
    }

    private boolean confirmWith(Purpose purpose, boolean create) {
        String category = purpose.category;
        String tag = purpose.tag;
        String customNote = noteInput == null ? "" : noteInput.getText().toString().trim();
        String finalNote = customNote.isEmpty() ? null : customNote;
        boolean saveRule = autoRuleCheck != null && autoRuleCheck.isChecked()
                && SmartPurposePredictor.hasExplicitMerchant(tx.merchant, tx.sourceApp);
        if (!store.confirmPurpose(tx, purpose, finalNote, create)) {
            Toast.makeText(this, "保存失败，账单或分类已变化，请重新打开", Toast.LENGTH_SHORT).show();
            return false;
        }
        if (saveRule) {
            SmartRuleStore.saveCustomRule(this, new SmartRuleStore.CustomRule(tx.merchant, tx.type, category, tag, true));
        }
        cancelNotifications();
        if ("expense".equals(tx.type)) {
            Transaction updated = store.transactionById(tx.id);
            if (updated != null) AutoSaveManager.checkBudgetAlerts(this, store, updated);
        }
        LedgerWidgetProvider.updateAllWidgets(this);
        Toast.makeText(this, (create ? "已保存并确认 · " : "已确认 · ") + purpose.label()
                + (saveRule ? "（已记住该商户）" : ""), Toast.LENGTH_SHORT).show();
        if (!continueQueue || !advanceToNextPending()) finish();
        return true;
    }

    private void showConvertToGoldDialog(final boolean isBuy) {
        if (tx == null) return;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 12), Ui.dp(this, 20), Ui.dp(this, 4));
        box.addView(Ui.text(this, "交易金额：¥" + PaymentParser.formatMoney(tx.amountCents), 14, Ui.INK, Typeface.BOLD));
        box.addView(Ui.spacer(this, 8));
        EditText gramsInput = new EditText(this);
        gramsInput.setHint("黄金克重（留空则按当前金价自动推算）");
        gramsInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        double detected = AutoSaveManager.extractExplicitGoldGrams(tx.rawText);
        if (detected > 0) gramsInput.setText(String.valueOf(detected));
        box.addView(gramsInput);
        box.addView(Ui.spacer(this, 6));
        box.addView(Ui.text(this,
                isBuy ? "买金将作为「浙商银行 → 黄金交易池」内部转换，不计入本月支出。"
                        : "卖金将自动匹配持仓买入成本，实际平仓利润计入本月「黄金收益」收入。",
                12, Ui.MUTED, Typeface.NORMAL));
        new AlertDialog.Builder(this)
                .setTitle(isBuy ? "转为买金交易" : "转为卖金平仓交易")
                .setView(box)
                .setPositiveButton("确定转换", (d, w) -> {
                    double grams = 0.0;
                    String gStr = gramsInput.getText().toString().trim();
                    if (!gStr.isEmpty()) {
                        try { grams = Double.parseDouble(gStr); } catch (NumberFormatException ignored) {}
                    }
                    TransactionStore.GoldTradeResult res = store.convertTransactionToGoldTrade(tx.id, isBuy, grams, 0L);
                    if (!res.success) {
                        Toast.makeText(this, res.errorMessage, Toast.LENGTH_LONG).show();
                        return;
                    }
                    cancelNotifications();
                    LedgerWidgetProvider.updateAllWidgets(this);
                    String gramLabel = TransactionStore.formatGrams(res.grams);
                    String profitMsg = (!isBuy && res.realizedProfitCents != 0L)
                            ? (" · 收益 " + (res.realizedProfitCents >= 0 ? "+" : "-")
                            + "¥" + PaymentParser.formatMoney(Math.abs(res.realizedProfitCents)) + " 已计入收入")
                            : (isBuy ? "（不计支出）" : "");
                    Toast.makeText(this, "已转为" + (isBuy ? "买金 " : "卖金 ") + gramLabel + profitMsg, Toast.LENGTH_LONG).show();
                    if (continueQueue && advanceToNextPending()) return;
                    finish();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showConvertToTransferDialog() {
        if (tx == null) return;
        showConvertToTransferDialog("expense".equals(tx.type));
    }

    private void showConvertToTransferDialog(final boolean expenseOut) {
        if (tx == null) return;
        final String currentAccount = tx.accountName == null ? "" : tx.accountName;
        List<String> rawAccounts = store.cashAccountNames(false);
        final List<String> candidates = new ArrayList<>();
        // 银行卡转出时优先把「支付宝余额（余额宝）」置顶，方便一键选择
        if (!TransactionStore.ALIPAY_BALANCE_ACCOUNT.equals(currentAccount)
                && rawAccounts.contains(TransactionStore.ALIPAY_BALANCE_ACCOUNT)) {
            candidates.add(TransactionStore.ALIPAY_BALANCE_ACCOUNT);
        }
        for (String acc : rawAccounts) {
            if (!acc.equals(currentAccount) && !candidates.contains(acc)) {
                candidates.add(acc);
            }
        }
        if (candidates.isEmpty()) {
            Toast.makeText(this, "没有可选的对方账户", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            String acc = candidates.get(i);
            labels[i] = TransactionStore.ALIPAY_BALANCE_ACCOUNT.equals(acc)
                    ? "支付宝余额（余额宝）" : acc;
        }
        String title = expenseOut
                ? ("从「" + currentAccount + "」转出到哪个账户？（不计收支）")
                : ("从哪个账户转入到「" + currentAccount + "」？（不计收支）");
        String flipLabel = expenseOut
                ? ("⇄ 改为：转入到「" + currentAccount + "」")
                : ("⇄ 改为：从「" + currentAccount + "」转出");
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(labels, (dialog, which) -> {
                    String other = candidates.get(which);
                    String fromAcc = expenseOut ? currentAccount : other;
                    String toAcc = expenseOut ? other : currentAccount;
                    String customNote = noteInput == null ? "" : noteInput.getText().toString().trim();
                    String finalNote = customNote.isEmpty() ? tx.note : customNote;
                    if (store.updateTransactionToTransfer(tx.id, fromAcc, toAcc, tx.amountCents,
                            tx.sourceApp, toAcc, finalNote, true)) {
                        cancelNotifications();
                        LedgerWidgetProvider.updateAllWidgets(this);
                        Toast.makeText(this, "已转为内部转账（不计收支）：" + fromAcc + " → " + toAcc,
                                Toast.LENGTH_SHORT).show();
                        if (continueQueue && advanceToNextPending()) return;
                        finish();
                    } else {
                        Toast.makeText(this, "转换失败，请点「修改详情」调整", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton(flipLabel, (d, w) -> showConvertToTransferDialog(!expenseOut))
                .setNegativeButton("取消", null)
                .show();
    }

    private void cancelNotifications() {
        if (tx != null) {
            NotificationHelper.cancelSmartConfirm(this, tx);
            PaymentAccessibilityService.dismissSmartConfirm(tx.id);
        }
    }

    private String buildSnippet(Transaction item) {
        StringBuilder sb = new StringBuilder();
        if (item.sourceApp != null && !item.sourceApp.isEmpty()) {
            sb.append(item.sourceApp);
        }
        if (item.merchant != null && !item.merchant.isEmpty() && !item.merchant.equals(item.category)) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(item.merchant);
        }
        if (item.rawText != null && !item.rawText.isEmpty()) {
            String compact = item.rawText.replace('\n', ' ').trim();
            if (compact.length() > 64) compact = compact.substring(0, 64) + "…";
            if (sb.length() > 0) sb.append(" | ");
            sb.append(compact);
        }
        return sb.toString();
    }
}
