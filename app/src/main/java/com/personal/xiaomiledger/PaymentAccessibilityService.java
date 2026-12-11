package com.personal.xiaomiledger;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class PaymentAccessibilityService extends AccessibilityService {
    private static final Set<String> TARGET_PACKAGES = new HashSet<>(Arrays.asList(
            "com.tencent.mm", "com.eg.android.AlipayGphone", "com.taobao.taobao", "com.unionpay"));
    private static final Pattern ORDER_REF_PATTERN = Pattern.compile("(?:交易单号|订单号|商户单号)[:：\\s]*([a-zA-Z0-9-]{4,})");
    private static final Pattern UNIONPAY_TX_TIME_PATTERN = Pattern.compile(
            "交易时间[:：\\s]*(\\d{4}-\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}:\\d{2})");
    private static final long UNIONPAY_FRESH_DETAIL_WINDOW_MS = 90_000L;
    private static volatile PaymentAccessibilityService activeService;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WindowManager windowManager;
    private View overlayView;
    private long overlayTransactionId;
    private String lastResultIdentity = "";
    private String lastResultPackage = "";
    private String lastResultRaw = "";
    private String lastDeliveryKey = "";
    private String lastOrderReference = "";
    private String lastContextRaw = "";
    private final Runnable overlayTimeout = this::removeOverlayNow;

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getPackageName() == null) return;
        int eventType = event.getEventType();
        if (eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return;
        String pkg = event.getPackageName().toString();
        if (!TARGET_PACKAGES.contains(pkg)) return;
        String pkgSourceLabel = PaymentParser.sourceNameForPackage(pkg);
        if (SmartRuleStore.isBlockedSource(this, pkg, pkgSourceLabel)) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        String raw;
        try {
            if (root.getPackageName() != null && !pkg.contentEquals(root.getPackageName())) return;
            StringBuilder text = new StringBuilder();
            appendNodeText(root, text, 0);
            raw = text.toString().replaceAll("\\s+", " ").trim();
        } finally {
            root.recycle();
        }
        long now = System.currentTimeMillis();
        if (!looksLikePaymentResult(pkg, raw)) {
            if (pkg.equals(lastResultPackage)) lastResultIdentity = "";
            if (!raw.equals(lastContextRaw)) {
                lastContextRaw = raw;
                PaymentContextStore.rememberIfUseful(this, pkg, raw, now, false);
            }
            return;
        }
        lastContextRaw = "";
        ParsedPayment payment = PaymentParser.parseRawText(pkg, raw, now);
        if (payment == null) return;
        if (SmartRuleStore.isBlockedSource(this, pkg, payment.sourceApp)) return;
        payment = PaymentContextStore.enrichBankPayment(this, payment);
        PaymentContextStore.rememberIfUseful(this, pkg, payment.rawText, now, true);
        String identity = pkg + "|" + payment.type + "|" + payment.amountCents;
        String order = orderReference(raw);
        boolean sameDelivery = pkg.equals(lastResultPackage) && identity.equals(lastResultIdentity)
                && (order.isEmpty() || lastOrderReference.isEmpty() || order.equals(lastOrderReference));
        if (sameDelivery && payment.rawText.equals(lastResultRaw)) return;
        if (sameDelivery) payment.notificationKey = lastDeliveryKey;
        else {
            lastDeliveryKey = payment.notificationKey;
            lastOrderReference = "";
        }
        if (!order.isEmpty()) lastOrderReference = order;
        lastResultIdentity = identity;
        lastResultPackage = pkg;
        lastResultRaw = payment.rawText;
        try (TransactionStore store = new TransactionStore(this)) {
            if (AutoSaveManager.tryAutoSave(this, store, payment, false)) return;
            if (AutoSaveManager.shouldDeferWalletPayment(store, payment)) {
                boolean isPrimary = RecentPaymentGate.registerPendingWalletReminder(this, payment);
                if (isPrimary) {
                    AutoSaveManager.scheduleDeferredWalletPayment(this, payment, "金额或账户待补全");
                }
                return;
            }
            if (RecentPaymentGate.wasReminded(this, payment)) return;
            RecentPaymentGate.markReminded(this, payment);
            store.logAutoRecord("recognized", payment.sourceApp, payment.rawText,
                    "金额或账户待补全", payment.amountCents, 0L, "",
                    payment.notificationKey == null ? "" : payment.notificationKey);
            NotificationHelper.showPending(this, payment);
        } catch (RuntimeException ignored) {
            lastResultIdentity = ""; // A failed write may be retried by the next event.
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        activeService = this;
    }

    static boolean tryShowSmartConfirm(long transactionId) {
        PaymentAccessibilityService service = activeService;
        if (service == null || transactionId <= 0) return false;
        service.mainHandler.post(() -> service.showSmartOverlay(transactionId));
        return true;
    }

    static void dismissSmartConfirm(long transactionId) {
        PaymentAccessibilityService service = activeService;
        if (service != null) service.mainHandler.post(() -> {
            if (service.overlayTransactionId == transactionId) service.removeOverlayNow();
        });
    }

    private void showSmartOverlay(long transactionId) {
        if (activeService != this) return;
        try (TransactionStore store = new TransactionStore(this)) {
            Transaction tx = store.transactionById(transactionId);
            if (tx == null || tx.confirmStatus != Transaction.CONFIRM_PENDING) return;
            List<SmartPurposePredictor.PurposeSuggestion> suggestions = SmartPurposePredictor.predict(this, store, tx);
            removeOverlayNow();
            if (windowManager == null) windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
            if (windowManager == null) return;
            View view = buildSmartOverlay(tx, suggestions);
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.BOTTOM;
            windowManager.addView(view, params);
            overlayView = view;
            overlayTransactionId = transactionId;
            mainHandler.postDelayed(overlayTimeout, 12000L);
        } catch (RuntimeException ignored) {
            removeOverlayNow(); // The already posted notification remains the fallback.
        }
    }

    private View buildSmartOverlay(Transaction tx, List<SmartPurposePredictor.PurposeSuggestion> suggestions) {
        LinearLayout shell = new LinearLayout(this);
        shell.setPadding(dp(12), dp(8), dp(12), dp(16));
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(14), dp(18), dp(14));
        card.setBackground(Ui.bg(this, Color.WHITE, 22));
        shell.addView(card, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView title = Ui.text(this, "已自动入账 · 确认用途", 15, Ui.MUTED, Typeface.BOLD);
        card.addView(title);
        String amtDisplay;
        if ("income".equals(tx.type)) {
            amtDisplay = tx.amountCents >= 0
                    ? ("+ ¥" + PaymentParser.formatMoney(tx.amountCents))
                    : ("− ¥" + PaymentParser.formatMoney(Math.abs(tx.amountCents)));
        } else if ("refund".equals(tx.type)) {
            amtDisplay = "+ ¥" + PaymentParser.formatMoney(tx.amountCents);
        } else {
            amtDisplay = "− ¥" + PaymentParser.formatMoney(tx.amountCents);
        }
        TextView amount = Ui.text(this, amtDisplay, 30, Ui.INK, Typeface.BOLD);
        amount.setPadding(0, dp(8), 0, dp(4));
        card.addView(amount);
        String merchant = tx.merchant == null || tx.merchant.isEmpty() ? tx.sourceApp : tx.merchant;
        TextView detail = Ui.text(this, merchant + " · " + tx.accountName, 13, Ui.MUTED, Typeface.NORMAL);
        detail.setMaxLines(2);
        card.addView(detail);
        int count = Math.min(6, suggestions.size());
        for (int start = 0; start < count; start += 3) {
            LinearLayout row = new LinearLayout(this);
            row.setPadding(0, dp(8), 0, 0);
            for (int i = start; i < Math.min(start + 3, count); i++) {
                SmartPurposePredictor.PurposeSuggestion item = suggestions.get(i);
                Button chip = button(item.emoji + " " + item.tag);
                chip.setTextSize(14);
                chip.setOnClickListener(v -> {
                    if (QuickConfirmReceiver.confirm(this, tx.id, item.category, item.tag)) {
                        removeOverlayNow();
                        Toast.makeText(this, "已确认 · " + item.tag, Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "请通过通知查看账单状态", Toast.LENGTH_SHORT).show();
                    }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(46), 1);
                lp.setMargins(dp(2), 0, dp(2), 0);
                row.addView(chip, lp);
            }
            card.addView(row);
        }
        LinearLayout actions = new LinearLayout(this);
        actions.setPadding(0, dp(10), 0, 0);
        Button more = button("更多");
        more.setOnClickListener(v -> {
            removeOverlayNow();
            try {
                Intent intent = QuickConfirmActivity.intentForTransaction(this, tx.id);
                startActivity(intent);
            } catch (RuntimeException ignored) {
                Toast.makeText(this, "请点击通知选择用途", Toast.LENGTH_SHORT).show();
            }
        });
        actions.addView(more, new LinearLayout.LayoutParams(0, dp(44), 1));
        Button ignore = button("忽略");
        ignore.setOnClickListener(v -> {
            try (TransactionStore store = new TransactionStore(this)) {
                Transaction current = store.transactionById(tx.id);
                if (current != null && store.ignorePendingTransaction(tx.id)) {
                    NotificationHelper.cancelSmartConfirm(this, current);
                    AutoSaveManager.refreshWidgets(this);
                    Toast.makeText(this, "已忽略该笔记录", Toast.LENGTH_SHORT).show();
                }
            } catch (RuntimeException ignored) {
                Toast.makeText(this, "操作失败，可稍后从通知重试", Toast.LENGTH_SHORT).show();
            }
            removeOverlayNow();
        });
        actions.addView(ignore, new LinearLayout.LayoutParams(0, dp(44), 1));
        card.addView(actions);
        return shell;
    }

    private Button button(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(Ui.INK);
        button.setBackground(Ui.bg(this, Color.rgb(245, 247, 250), 12));
        return button;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private void removeOverlayNow() {
        mainHandler.removeCallbacks(overlayTimeout);
        if (overlayView != null && windowManager != null) {
            try { windowManager.removeView(overlayView); } catch (RuntimeException ignored) {}
        }
        overlayView = null;
        overlayTransactionId = 0;
    }

    @Override
    public void onInterrupt() { mainHandler.post(this::removeOverlayNow); }

    @Override
    public boolean onUnbind(Intent intent) {
        if (activeService == this) activeService = null;
        mainHandler.post(this::removeOverlayNow);
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (activeService == this) activeService = null;
        mainHandler.removeCallbacksAndMessages(null);
        removeOverlayNow();
        super.onDestroy();
    }

    private void appendNodeText(AccessibilityNodeInfo node, StringBuilder builder, int depth) {
        if (node == null || depth > 18 || builder.length() > 5000) return;
        if (node.getText() != null) builder.append(' ').append(node.getText());
        if (node.getContentDescription() != null) builder.append(' ').append(node.getContentDescription());
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try { appendNodeText(child, builder, depth + 1); } finally { child.recycle(); }
            }
        }
    }

    private static String orderReference(String raw) {
        Matcher matcher = ORDER_REF_PATTERN.matcher(raw);
        return matcher.find() ? matcher.group(1) : "";
    }

    private boolean looksLikePaymentResult(String pkg, String raw) {
        if (containsAny(raw, "松开刷新", "扫一扫", "收付款", "基金详情", "收益明细", "资金明细", "余额宝体验金")) {
            return false;
        }
        boolean paymentDone = containsAny(raw, "支付成功", "付款成功", "消费成功", "交易成功",
                "交易完成", "付款完成", "支付完成", "已支付", "扣款成功",
                "收款到账", "到账成功", "转账成功", "你已收款", "已收款", "资金已存入零钱");
        boolean transferDone = containsAny(raw, "转入成功", "成功转入", "已转入余额宝", "余额宝转入成功",
                "转出成功", "成功转出", "已转出", "转出申请已提交", "提现申请已提交", "已提交转出申请",
                "提现成功", "充值成功", "存入成功");
        boolean freshUnionPayDetail = "com.unionpay".equals(pkg)
                && isFreshUnionPayDetailScreen(raw, System.currentTimeMillis());
        boolean wechatFriendTransfer = "com.tencent.mm".equals(pkg)
                && looksLikeWechatFriendTransferResult(raw);
        if (!paymentDone && !transferDone && !freshUnionPayDetail && !wechatFriendTransfer) {
            return false;
        }
        boolean hasCurrencyOrAmount = containsAny(raw, "¥", "￥", "元", "人民币", "RMB", "CNY")
                || "com.taobao.taobao".equals(pkg)
                || ("com.unionpay".equals(pkg) && raw.matches(".*\\d+\\.\\d{2}.*"))
                || (transferDone && raw.matches(".*\\d+(?:\\.\\d{1,2})?.*"));
        return hasCurrencyOrAmount && !containsAny(raw, "验证码", "登录", "密码", "银行卡号");
    }

    /**
     * 识别微信向好友发起转账后的实时结果页（如「待 张三 确认收款 ¥100.00 1天内朋友未确认，将退还给你 完成」），
     * 严格排除聊天列表/对话窗口、历史转账详情页（含“转账时间/提醒对方收款”）以及好友转给你但尚未收款的页面（含“待你收款/退还给对方”）。
     */
    static boolean looksLikeWechatFriendTransferResult(String raw) {
        if (raw == null || raw.isEmpty()) return false;
        if (raw.contains("按住 说话") || raw.contains("切换到按住说话") || raw.contains("更多功能按钮")
                || raw.contains("转账时间") || raw.contains("收款时间") || raw.contains("退还时间")
                || raw.contains("已过期") || raw.contains("已退还") || raw.contains("已被领取")
                || raw.contains("提醒对方收款") || raw.contains("重发转账消息") || raw.contains("面对面收钱")
                || raw.contains("待你收款") || raw.contains("待你确认") || raw.contains("退还给对方")
                || raw.contains("向你转账") || raw.contains("给你转账")
                || raw.contains("验证码") || raw.contains("登录") || raw.contains("密码")) {
            return false;
        }
        boolean waitingFriendAccept = (raw.contains("待") || raw.contains("等待"))
                && (raw.contains("确认收款") || raw.contains("对方收款") || raw.contains("朋友收款"));
        boolean transferSubmitted = raw.contains("转账成功") || raw.contains("已发起转账")
                || raw.contains("转账已发起") || raw.contains("将退还给你")
                || raw.contains("1天内朋友未确认") || raw.contains("24小时内朋友未确认");
        return waitingFriendAccept || transferSubmitted;
    }

    /**
     * 云闪付在部分商户扫码/NFC 支付后会直接跳转「银联交易详情」页；
     * 仅当页面中的「交易时间」距离当前不超过 90 秒时才视为刚完成的实付结果，
     * 避免用户日后翻看历史账单详情时重复入账。
     */
    static boolean isFreshUnionPayDetailScreen(String raw, long nowMillis) {
        if (raw == null || raw.isEmpty()) return false;
        if (!raw.contains("交易详情")) return false;
        if (!raw.contains("消费") && !raw.contains("付款") && !raw.contains("退款")) return false;
        Matcher m = UNIONPAY_TX_TIME_PATTERN.matcher(raw);
        if (!m.find()) return false;
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA);
        fmt.setLenient(false);
        try {
            Date parsed = fmt.parse(m.group(1));
            if (parsed == null) return false;
            long diff = nowMillis - parsed.getTime();
            return diff >= -30_000L && diff <= UNIONPAY_FRESH_DETAIL_WINDOW_MS;
        } catch (ParseException ignored) {
            return false;
        }
    }

    private boolean containsAny(String raw, String... words) {
        for (String word : words) if (raw.contains(word)) return true;
        return false;
    }
}
