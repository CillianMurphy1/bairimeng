package com.personal.xiaomiledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/**
 * 钱迹风「自动记账日志」页：
 * - 每条识别日志均可点击进入操作菜单：修改关联账单 / 补录失败消息 / 直达对应资金账户调余额 / 跳转基金与黄金持仓
 * - 顶部右上角提供「资金账户」直达入口，随时修正各银行卡与交易池状态
 */
public class AutoLogActivity extends Activity {
    private TransactionStore store;
    private LinearLayout listCard;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applyBackground(this);
        store = new TransactionStore(this);
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderLogs();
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
        root.setPadding(Ui.dp(this, 16), Ui.statusBarHeight(this) + Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 30));
        Ui.applyBottomNavInset(root, 30);
        scroll.addView(root);

        LinearLayout top = Ui.row(this);
        TextView back = Ui.text(this, "‹", 34, Ui.INK, Typeface.NORMAL);
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(v -> finish());
        top.addView(back, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        top.addView(Ui.text(this, "自动记账日志", 22, Ui.INK, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView smartBtn = Ui.text(this, "智能中心", 13, Ui.ACCENT_DARK, Typeface.BOLD);
        smartBtn.setBackground(Ui.bg(this, Ui.ACCENT_SOFT, 999));
        smartBtn.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        smartBtn.setOnClickListener(v -> startActivity(new Intent(this, SmartCenterActivity.class)));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.setMargins(0, 0, Ui.dp(this, 6), 0);
        top.addView(smartBtn, sLp);

        TextView accountsBtn = Ui.text(this, "资金账户", 13, Ui.ACCENT, Typeface.BOLD);
        accountsBtn.setBackground(Ui.bg(this, Ui.ACCENT_SOFT, 999));
        accountsBtn.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        accountsBtn.setOnClickListener(v -> showAccountPickerDialog());
        top.addView(accountsBtn);
        root.addView(top);
        root.addView(Ui.spacer(this, 10));

        TextView tip = Ui.text(this, "点击任意一条识别记录，可修改账单金额、补录漏记消息，或直达资金账户 / 黄金交易池调整。",
                12, Ui.MUTED, Typeface.NORMAL);
        tip.setBackground(Ui.bg(this, Ui.ACCENT_SOFT, 12));
        tip.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        root.addView(tip, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(Ui.spacer(this, 12));

        listCard = Ui.card(this);
        root.addView(listCard);
        setContentView(scroll);
        renderLogs();
    }

    private void renderLogs() {
        if (listCard == null) return;
        listCard.removeAllViews();
        listCard.addView(Ui.text(this, "最近识别", 18, Ui.INK, Typeface.BOLD));
        listCard.addView(Ui.spacer(this, 8));
        List<AutoRecordLog> logs = store.autoLogs(80);
        if (logs.isEmpty()) {
            TextView empty = Ui.text(this, "暂时没有自动识别记录。", 15, Ui.MUTED, Typeface.NORMAL);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, Ui.dp(this, 28), 0, Ui.dp(this, 22));
            listCard.addView(empty);
            return;
        }
        for (int i = 0; i < logs.size(); i++) {
            if (i > 0) {
                listCard.addView(Ui.line(this));
            }
            listCard.addView(logRow(logs.get(i)));
        }
    }

    private LinearLayout logRow(AutoRecordLog log) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> showLogActionDialog(log));

        LinearLayout line = Ui.row(this);
        TextView status = Ui.text(this, statusLabel(log.status), 13, statusColor(log.status), Typeface.BOLD);
        status.setGravity(Gravity.CENTER);
        status.setBackground(Ui.bg(this, statusBg(log.status), 999));
        line.addView(status, new LinearLayout.LayoutParams(Ui.dp(this, 58), Ui.dp(this, 28)));

        TextView info = Ui.text(this, safe(log.sourceApp) + "  " + TransactionStore.formatDateTime(log.createdAt),
                13, Ui.MUTED, Typeface.BOLD);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        infoLp.setMargins(Ui.dp(this, 10), 0, Ui.dp(this, 8), 0);
        line.addView(info, infoLp);

        if (log.amountCents > 0) {
            TextView amount = Ui.text(this, "¥" + PaymentParser.formatMoney(log.amountCents), 15, Ui.INK, Typeface.BOLD);
            amount.setGravity(Gravity.END);
            line.addView(amount);
        }
        row.addView(line);
        row.addView(Ui.spacer(this, 6));

        LinearLayout msgLine = Ui.row(this);
        TextView msg = Ui.text(this, safe(log.message), 14, Ui.INK, Typeface.NORMAL);
        msgLine.addView(msg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        boolean savedOrDup = "saved".equals(log.status) || "duplicate".equals(log.status);
        TextView actionTag = Ui.text(this, savedOrDup ? "修改 ›" : "补录 ›", 12, Ui.ACCENT, Typeface.BOLD);
        actionTag.setPadding(Ui.dp(this, 8), Ui.dp(this, 2), 0, Ui.dp(this, 2));
        msgLine.addView(actionTag);
        row.addView(msgLine);

        if (log.rawText != null && log.rawText.length() > 0) {
            row.addView(Ui.spacer(this, 3));
            row.addView(Ui.text(this, truncate(log.rawText), 12, Ui.MUTED, Typeface.NORMAL));
        }
        return row;
    }

    private void showLogActionDialog(AutoRecordLog log) {
        Transaction linked = store.findTransactionForLog(log);
        String accountName = resolveAccountName(log, linked);
        boolean goldRelated = isGoldRelated(log, accountName);

        final List<String> labels = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();

        if (linked != null) {
            labels.add("✏️ 修改这笔账单（¥" + PaymentParser.formatMoney(linked.amountCents) + "）");
            actions.add(() -> startActivity(EditTransactionActivity.intentForTransaction(this, linked.id)));
        } else {
            labels.add("📝 补录 / 修正为新账单");
            actions.add(() -> startActivity(EditTransactionActivity.intentForLogRecovery(this, log)));
        }

        if (accountName.length() > 0 && !isDerivedInvestmentAccount(accountName)) {
            labels.add("💳 修改「" + accountName + "」账户余额");
            actions.add(() -> showAdjustAccountBalanceDialog(accountName));
        }

        if (goldRelated) {
            labels.add("🪙 前往「基金与黄金」调整黄金交易池 / 持仓");
            actions.add(() -> startActivity(new Intent(this, InvestmentActivity.class)));
        }

        labels.add("🏦 选择其他资金账户修改余额");
        actions.add(this::showAccountPickerDialog);

        final String sourceKey = log.sourceApp == null ? "" : log.sourceApp.trim();
        if (!sourceKey.isEmpty() && !"手动".equals(sourceKey)) {
            labels.add("🚫 屏蔽「" + sourceKey + "」通知（不再识别）");
            actions.add(() -> confirmBlockSource(sourceKey));
        }

        new AlertDialog.Builder(this)
                .setTitle(safe(log.sourceApp) + " · " + TransactionStore.formatDateTime(log.createdAt))
                .setItems(labels.toArray(new String[0]), (dialog, which) -> actions.get(which).run())
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmBlockSource(String sourceKey) {
        new AlertDialog.Builder(this)
                .setTitle("屏蔽该通知来源？")
                .setMessage("屏蔽「" + sourceKey + "」后，后续来自该来源的通知将不再触发自动记账弹窗。随时可在「智能中心」解除屏蔽。")
                .setPositiveButton("确认屏蔽", (d, w) -> {
                    SmartRuleStore.blockSource(this, sourceKey);
                    Toast.makeText(this, "已屏蔽「" + sourceKey + "」通知", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showAccountPickerDialog() {
        List<Account> accounts = store.accounts();
        if (accounts.isEmpty()) {
            Toast.makeText(this, "暂无资金账户", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] items = new String[accounts.size()];
        for (int i = 0; i < accounts.size(); i++) {
            Account acc = accounts.get(i);
            String tag = isDerivedInvestmentAccount(acc.name) ? "（进入持仓页调整）" : "";
            items[i] = acc.name + "  ¥" + PaymentParser.formatMoney(acc.balanceCents) + tag;
        }
        new AlertDialog.Builder(this)
                .setTitle("选择资金账户")
                .setItems(items, (dialog, which) -> {
                    Account chosen = accounts.get(which);
                    if (isDerivedInvestmentAccount(chosen.name)) {
                        startActivity(new Intent(this, InvestmentActivity.class));
                    } else {
                        showAdjustAccountBalanceDialog(chosen.name);
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void showAdjustAccountBalanceDialog(String accountName) {
        long currentCents = 0L;
        for (Account acc : store.accounts()) {
            if (accountName.equals(acc.name)) {
                currentCents = acc.balanceCents;
                break;
            }
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 12), Ui.dp(this, 20), Ui.dp(this, 4));
        box.addView(Ui.text(this, "当前余额：¥" + PaymentParser.formatMoney(currentCents) + "（平账不会改动黄金克重）",
                13, Ui.MUTED, Typeface.NORMAL));
        box.addView(Ui.spacer(this, 10));

        EditText input = new EditText(this);
        input.setHint("输入新的账户余额（元）");
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        input.setText(PaymentParser.formatMoney(currentCents));
        input.setSelection(input.getText().length());
        box.addView(input);

        new AlertDialog.Builder(this)
                .setTitle("修改「" + accountName + "」余额")
                .setView(box)
                .setPositiveButton("保存", (dialog, which) -> {
                    Long newCents = TransactionStore.parseYuanToCents(input.getText().toString());
                    if (newCents == null) {
                        Toast.makeText(this, "请输入正确金额（最多两位小数）", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    store.setAccountBalance(accountName, newCents);
                    AutoSaveManager.refreshWidgets(this);
                    Toast.makeText(this, "「" + accountName + "」余额已更新为 ¥" + TransactionStore.formatMoneySigned(newCents),
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private String resolveAccountName(AutoRecordLog log, Transaction linked) {
        if (linked != null) {
            if (linked.accountName != null && linked.accountName.length() > 0
                    && !"未确认账户".equals(linked.accountName)
                    && !isDerivedInvestmentAccount(linked.accountName)) {
                return linked.accountName;
            }
            if (linked.targetAccountName != null && linked.targetAccountName.length() > 0
                    && !"未确认账户".equals(linked.targetAccountName)
                    && !isDerivedInvestmentAccount(linked.targetAccountName)) {
                return linked.targetAccountName;
            }
        }
        if (log.accountName != null && log.accountName.length() > 0 && !"未确认账户".equals(log.accountName)) {
            return log.accountName;
        }
        String inferred = store.inferAccount(log.rawText, log.sourceApp);
        return "未确认账户".equals(inferred) ? "" : inferred;
    }

    private boolean isGoldRelated(AutoRecordLog log, String accountName) {
        String text = (log.rawText == null ? "" : log.rawText) + " "
                + (log.message == null ? "" : log.message) + " "
                + (log.sourceApp == null ? "" : log.sourceApp) + " " + accountName;
        return text.contains("黄金") || text.contains("买金") || text.contains("卖金")
                || text.contains("积存金") || text.contains("浙商") || text.contains("京东金融");
    }

    private boolean isDerivedInvestmentAccount(String name) {
        return TransactionStore.isDerivedInvestmentAccount(name);
    }

    private String statusLabel(String status) {
        if ("duplicate".equals(status)) return "合并";
        if ("saved".equals(status)) return "保存";
        if ("ignored".equals(status)) return "忽略";
        return "待补";
    }

    private int statusColor(String status) {
        if ("duplicate".equals(status) || "ignored".equals(status)) return Ui.MUTED;
        if ("saved".equals(status)) return Ui.SUCCESS;
        return Ui.ACCENT;
    }

    private int statusBg(String status) {
        if ("duplicate".equals(status) || "ignored".equals(status)) return Ui.ADJUST_BG;
        if ("saved".equals(status)) return Ui.INCOME_BG;
        return Ui.TRANSFER_BG;
    }

    private String safe(String value) {
        return value == null || value.length() == 0 ? "未填写" : value;
    }

    private String truncate(String value) {
        return value.length() <= 100 ? value : value.substring(0, 100) + "...";
    }
}
