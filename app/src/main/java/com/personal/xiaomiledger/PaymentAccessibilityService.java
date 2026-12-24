package com.personal.xiaomiledger;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class PaymentAccessibilityService extends AccessibilityService {
    private static final String LOG_TAG = "LedgerA11y";
    private static final Set<String> TARGET_PACKAGES = new HashSet<>(Arrays.asList(
            "com.tencent.mm", "com.eg.android.AlipayGphone", "com.taobao.taobao", "com.unionpay"));
    private static final Pattern ORDER_REF_PATTERN = Pattern.compile("(?:交易单号|订单号|商户单号)[:：\\s]*([a-zA-Z0-9-]{4,})");
    private static final Pattern UNIONPAY_TX_TIME_PATTERN = Pattern.compile(
            "交易时间[:：\\s]*(\\d{4}-\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}:\\d{2})");
    private static final Pattern REFUND_TIME_PATTERN = Pattern.compile(
            "(?:退款时间|退还时间|到账时间|退回时间)[:：\\s]*(\\d{4}[-年/]\\d{1,2}[-月/]\\d{1,2}[^\\n]{0,12})");
    private static final long UNIONPAY_FRESH_DETAIL_WINDOW_MS = 90_000L;
    private static final long REFUND_DETAIL_WINDOW_MS = 48L * 3600L * 1000L;
    private static volatile java.lang.ref.WeakReference<PaymentAccessibilityService> activeService =
            new java.lang.ref.WeakReference<>(null);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final RedPacketTracker redPacketTracker = new RedPacketTracker();
    private final FriendTransferTracker friendTransferTracker = new FriendTransferTracker();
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
                && eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                && eventType != AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
                && eventType != AccessibilityEvent.TYPE_VIEW_CLICKED
                && eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return;
        String pkg = event.getPackageName().toString();
        if (!TARGET_PACKAGES.contains(pkg)) return;
        String pkgSourceLabel = PaymentParser.sourceNameForPackage(pkg);
        if (SmartRuleStore.isBlockedSource(this, pkg, pkgSourceLabel)) return;
        String className = event.getClassName() == null ? "" : event.getClassName().toString();
        long now = System.currentTimeMillis();
        String raw = collectTextForPackage(pkg, event);
        if ("com.tencent.mm".equals(pkg)) {
            if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    && (className.contains("Remittance") || className.contains("UIPageFragmentActivity")
                    || className.contains("LuckyMoney") || className.contains("Wallet")
                    || className.contains("LauncherUI"))) {
                Log.d(LOG_TAG, "wx state cls=" + className + " rawLen=" + raw.length()
                        + " payDone=" + raw.contains("支付成功")
                        + " waitAcc=" + raw.contains("确认收款")
                        + " hasYen=" + (raw.contains("¥") || raw.contains("￥")));
            } else if (raw.contains("支付成功") || raw.contains("确认收款") || raw.contains("转账金额")) {
                Log.d(LOG_TAG, "wx hit evt=" + eventType + " cls=" + className + " rawLen=" + raw.length()
                        + " payDone=" + raw.contains("支付成功")
                        + " waitAcc=" + raw.contains("确认收款")
                        + " hasYen=" + (raw.contains("¥") || raw.contains("￥")));
            }
            RedPacketTracker.RedPacketEvent redPacketEvent = redPacketTracker.onWechatScreen(raw, className, now);
            if (redPacketEvent != null) {
                Log.d(LOG_TAG, "wx redpacket trigger amt=" + redPacketEvent.amountCents
                        + " acct=" + redPacketEvent.accountHint);
                dispatchWechatTrackedExpense(redPacketEvent.amountCents, redPacketEvent.accountHint,
                        "微信红包", "微信发红包", "redpacket", now);
                return;
            }
            FriendTransferTracker.TransferEvent transferEvent = friendTransferTracker.onWechatScreen(raw, className, now);
            if (transferEvent != null) {
                if (transferEvent.cancelled) {
                    Log.d(LOG_TAG, "wx transfer draft cancelled");
                    PaymentContextStore.clearUnconfirmedDraft(this, "微信");
                } else {
                    Log.d(LOG_TAG, "wx transfer trigger amt=" + transferEvent.amountCents
                            + " acct=" + transferEvent.accountHint);
                    dispatchWechatTrackedExpense(transferEvent.amountCents, transferEvent.accountHint,
                            transferEvent.recipient, "微信转账", "transfer", now);
                    return;
                }
            }
        } else if ("com.taobao.taobao".equals(pkg)) {
            if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    && (className.contains("TBBuy") || className.contains("CashDesk")
                    || className.contains("MiniLaucher") || className.contains("MspContainer")
                    || className.contains("UltronTradeHybrid") || className.contains("PayResult")
                    || className.contains("Alipay") || className.contains("Welcome"))) {
                Log.d(LOG_TAG, "tb state cls=" + className + " rawLen=" + raw.length()
                        + " payDone=" + raw.contains("支付成功")
                        + " hasCard=" + (raw.contains("银行") || raw.contains("储蓄卡"))
                        + " hasYen=" + (raw.contains("¥") || raw.contains("￥")));
            }
            if (className.contains("CashDesk") || className.contains("MiniLaucher")
                    || className.contains("MspContainer") || className.contains("PayResult")
                    || className.contains("Alipay")) {
                PaymentContextStore.markCashierEntered(this, "淘宝", now);
            } else if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    && (className.contains("taobao.tao.welcome.Welcome")
                    || className.contains("SearchActivity")
                    || className.contains("TTDetailActivity"))
                    && !PaymentContextStore.hasEnteredCashierRecently(this, "淘宝", now)) {
                PaymentContextStore.clearUnconfirmedDraft(this, "淘宝");
            }
        } else if ("com.eg.android.AlipayGphone".equals(pkg)) {
            if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    && (className.contains("MspContainer") || className.contains("PayResult")
                    || className.contains("Cashier") || className.contains("XRiver"))) {
                Log.d(LOG_TAG, "ali state cls=" + className + " rawLen=" + raw.length()
                        + " payDone=" + raw.contains("支付成功")
                        + " hasCard=" + (raw.contains("银行") || raw.contains("储蓄卡"))
                        + " hasYen=" + (raw.contains("¥") || raw.contains("￥")));
            }
        }
        if (raw.isEmpty()) return;
        if (!looksLikePaymentResult(pkg, raw)) {
            if (pkg.equals(lastResultPackage)) lastResultIdentity = "";
            if (!raw.equals(lastContextRaw)) {
                lastContextRaw = raw;
                PaymentContextStore.rememberIfUseful(this, pkg, raw, now, false);
            }
            return;
        }
        if ("com.tencent.mm".equals(pkg)) {
            friendTransferTracker.resetDraft();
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
        activeService = new java.lang.ref.WeakReference<>(this);
    }

    static boolean tryShowSmartConfirm(long transactionId) {
        PaymentAccessibilityService service = activeService.get();
        if (service == null || transactionId <= 0) return false;
        service.mainHandler.post(() -> service.showSmartOverlay(transactionId));
        return true;
    }

    static void dismissSmartConfirm(long transactionId) {
        PaymentAccessibilityService service = activeService.get();
        if (service != null) service.mainHandler.post(() -> {
            if (service.overlayTransactionId == transactionId) service.removeOverlayNow();
        });
    }

    private void showSmartOverlay(long transactionId) {
        if (activeService.get() != this) return;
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
                Button chip = button(item.emoji + " " + item.displayLabel());
                chip.setTextSize(14);
                chip.setOnClickListener(v -> {
                    if (QuickConfirmReceiver.confirm(this, tx.id, item.category, item.tag)) {
                        removeOverlayNow();
                        Toast.makeText(this, "已确认 · " + item.displayLabel(), Toast.LENGTH_SHORT).show();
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

    private void detachIfActive() {
        java.lang.ref.WeakReference<PaymentAccessibilityService> current = activeService;
        if (current.get() == this) current.clear();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        detachIfActive();
        mainHandler.post(this::removeOverlayNow);
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        detachIfActive();
        mainHandler.removeCallbacksAndMessages(null);
        removeOverlayNow();
        super.onDestroy();
    }

    /**
     * 遍历目标包名下的全部交互窗口 + 活跃窗口 + 事件源子树（含非重要节点与 event.getText()），
     * 解决系统指纹弹窗遮挡、微信自定义键盘/Kinda 弹窗拆窗与 Android 14/15 accessibilityDataSensitive 导致的 rawLen=0。
     */
    private String collectTextForPackage(String pkg, AccessibilityEvent event) {
        StringBuilder text = new StringBuilder();
        Set<Integer> visitedWindowIds = new HashSet<>();
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows != null) {
            for (AccessibilityWindowInfo win : windows) {
                if (win == null) continue;
                AccessibilityNodeInfo winRoot = win.getRoot();
                if (winRoot == null) continue;
                try {
                    if (winRoot.getPackageName() != null && pkg.contentEquals(winRoot.getPackageName())) {
                        visitedWindowIds.add(win.getId());
                        appendNodeText(winRoot, text, 0);
                    }
                } finally {
                    winRoot.recycle();
                }
            }
        }
        AccessibilityNodeInfo active = getRootInActiveWindow();
        if (active != null) {
            try {
                if (active.getPackageName() != null
                        && pkg.contentEquals(active.getPackageName())
                        && !visitedWindowIds.contains(active.getWindowId())) {
                    visitedWindowIds.add(active.getWindowId());
                    appendNodeText(active, text, 0);
                }
            } finally {
                active.recycle();
            }
        }
        if (event != null) {
            AccessibilityNodeInfo source = event.getSource();
            if (source != null) {
                AccessibilityNodeInfo top = source;
                try {
                    int hops = 0;
                    while (hops++ < 24) {
                        AccessibilityNodeInfo parent = top.getParent();
                        if (parent == null) break;
                        if (top != source) top.recycle();
                        top = parent;
                    }
                    if ((top.getPackageName() == null || pkg.contentEquals(top.getPackageName()))
                            && !visitedWindowIds.contains(top.getWindowId())) {
                        appendNodeText(top, text, 0);
                    } else if (text.length() == 0) {
                        appendNodeText(source, text, 0);
                    }
                } finally {
                    if (top != source) top.recycle();
                    source.recycle();
                }
            }
            if (text.length() == 0 && event.getText() != null) {
                for (CharSequence cs : event.getText()) {
                    if (cs != null) text.append(' ').append(cs);
                }
            }
        }
        return text.toString().replaceAll("\\s+", " ").trim();
    }

    private void appendNodeText(AccessibilityNodeInfo node, StringBuilder builder, int depth) {
        if (node == null || depth > 32 || builder.length() > 16000) return;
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
        if ("com.taobao.taobao".equals(pkg) && PaymentParser.isTaobaoOrderListOrLogisticsScreen(raw)) {
            return false;
        }
        String checkRaw = "com.taobao.taobao".equals(pkg) ? PaymentParser.taobaoPrimarySection(raw) : raw;
        if (checkRaw.isEmpty()) {
            return false;
        }
        if (containsAny(checkRaw, "松开刷新", "扫一扫", "收付款", "基金详情", "收益明细", "资金明细", "余额宝体验金")) {
            return false;
        }
        boolean paymentDone = containsAny(checkRaw, "支付成功", "付款成功", "消费成功", "交易成功",
                "交易完成", "付款完成", "支付完成", "已支付", "扣款成功",
                "收款到账", "到账成功", "转账成功", "你已收款", "已收款", "资金已存入零钱");
        boolean transferDone = containsAny(checkRaw, "转入成功", "成功转入", "已转入余额宝", "余额宝转入成功",
                "转出成功", "成功转出", "已转出", "转出申请已提交", "提现申请已提交", "已提交转出申请",
                "提现成功", "充值成功", "存入成功");
        boolean freshUnionPayDetail = "com.unionpay".equals(pkg)
                && isFreshUnionPayDetailScreen(checkRaw, System.currentTimeMillis());
        boolean wechatFriendTransfer = "com.tencent.mm".equals(pkg)
                && looksLikeWechatFriendTransferResult(checkRaw);
        boolean wechatRefundDetail = "com.tencent.mm".equals(pkg)
                && looksLikeWechatRefundResult(checkRaw, System.currentTimeMillis());
        if (!paymentDone && !transferDone && !freshUnionPayDetail && !wechatFriendTransfer && !wechatRefundDetail) {
            return false;
        }
        boolean hasCurrencyOrAmount = containsAny(checkRaw, "¥", "￥", "元", "人民币", "RMB", "CNY")
                || "com.taobao.taobao".equals(pkg)
                || ("com.unionpay".equals(pkg) && checkRaw.matches(".*\\d+\\.\\d{2}.*"))
                || (wechatFriendTransfer && checkRaw.matches(".*\\d+\\.\\d{2}.*"))
                || (transferDone && checkRaw.matches(".*\\d+(?:\\.\\d{1,2})?.*"));
        return hasCurrencyOrAmount && !containsAny(checkRaw, "验证码", "登录", "密码", "银行卡号");
    }

    private void dispatchWechatTrackedExpense(long amountCents, String accountHint,
                                              String merchant, String label, String keyTag, long now) {
        if (amountCents <= 0) return;
        String cleanHint = accountHint == null ? "" : accountHint;
        String cleanMerchant = merchant == null ? "" : merchant.trim();
        ParsedPayment payment = new ParsedPayment();
        payment.type = "expense";
        payment.amountCents = amountCents;
        payment.sourcePackage = "com.tencent.mm";
        payment.sourceApp = "微信";
        payment.merchant = cleanMerchant;
        payment.rawText = label
                + (cleanMerchant.isEmpty() || label.contains(cleanMerchant) ? "" : (" 给" + cleanMerchant))
                + " ¥" + PaymentParser.formatMoney(amountCents)
                + (cleanHint.isEmpty() ? "" : (" 付款方式：" + cleanHint));
        payment.occurredAt = now;
        payment.notificationKey = "access:com.tencent.mm:expense:" + amountCents + ":" + now + ":" + keyTag;
        if (ClassificationRules.isBankAccountName(cleanHint)) {
            payment.inferredAccountHint = cleanHint;
        } else if ("微信零钱".equals(cleanHint)) {
            payment.previewWalletAccount = "微信零钱";
        }
        if (SmartRuleStore.isBlockedSource(this, "com.tencent.mm", "微信")) return;
        payment = PaymentContextStore.enrichBankPayment(this, payment);
        PaymentContextStore.rememberIfUseful(this, "com.tencent.mm", payment.rawText, now, true);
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
                    payment.notificationKey);
            NotificationHelper.showPending(this, payment);
        } catch (RuntimeException ignored) {
        }
    }

    /**
     * 识别微信点开“退款到账通知 / 转账已退还 / 红包已退还”后的详情页（解决微信退款通知本身隐藏金额的情况）；
     * 排除聊天窗口与超过 48 小时的历史退款详情，避免翻看旧账单重复记退款。
     */
    static boolean looksLikeWechatRefundResult(String raw, long nowMillis) {
        if (raw == null || raw.isEmpty()) return false;
        if (raw.contains("按住 说话") || raw.contains("切换到按住说话") || raw.contains("更多功能按钮")
                || raw.contains("将退还") || raw.contains("将退回") || raw.contains("退还给对方")
                || raw.contains("验证码") || raw.contains("登录") || raw.contains("密码")) {
            return false;
        }
        if (!PaymentParser.isExplicitRefundNotice(raw)) {
            return false;
        }
        Matcher m = REFUND_TIME_PATTERN.matcher(raw);
        if (m.find()) {
            String ts = m.group(1).replace('年', '-').replace('月', '-').replace("日", "").replace('/', '-').trim();
            String[] patterns = {"yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd"};
            for (String p : patterns) {
                try {
                    SimpleDateFormat fmt = new SimpleDateFormat(p, Locale.CHINA);
                    fmt.setLenient(false);
                    Date d = fmt.parse(ts);
                    if (d != null) {
                        long diff = nowMillis - d.getTime();
                        return diff >= -60_000L && diff <= REFUND_DETAIL_WINDOW_MS;
                    }
                } catch (ParseException ignored) {
                }
            }
        }
        return true;
    }

    /**
     * 微信发红包状态机：
     * 微信发红包无独立“支付成功”页（认证后直接退回聊天页并新增一条“微信红包”气泡），也不推微信支付通知。
     * 通过追踪「聊天页已有红包数 -> 发红包编辑页(塞钱进红包) -> 密码/指纹确认弹窗 -> 直接返回聊天页」精确判定真实发出，
     * 若用户从确认弹窗取消返回编辑页则立刻清零 confirmSeen，避免任何误触发。
     */
    static final class RedPacketTracker {
        static final long MAX_AGE_MS = 30_000L;
        static final long CHAT_SETTLE_MS = 2_500L;

        static final class RedPacketEvent {
            final long amountCents;
            final String accountHint;
            final String draftRaw;

            RedPacketEvent(long amountCents, String accountHint, String draftRaw) {
                this.amountCents = amountCents;
                this.accountHint = accountHint == null ? "" : accountHint;
                this.draftRaw = draftRaw == null ? "" : draftRaw;
            }
        }

        private int preChatBubbleCount = 0;
        private long draftAmountCents = 0L;
        private long draftAt = 0L;
        private long confirmAt = 0L;
        private long returnedToChatAt = 0L;
        private boolean confirmSeen = false;
        private String confirmAccountHint = "";
        private String draftRaw = "";

        RedPacketEvent onWechatScreen(String raw, long now) {
            return onWechatScreen(raw, "", now);
        }

        RedPacketEvent onWechatScreen(String raw, String className, long now) {
            String cls = className == null ? "" : className;
            String text = raw == null ? "" : raw;
            if (cls.contains("LuckyMoney")) {
                if (draftAt <= 0L) draftAt = now;
                returnedToChatAt = 0L;
            }
            if (text.isEmpty()) return null;
            if (isWechatChatScreen(text, cls)) {
                int bubbles = countOccurrences(text, "微信红包");
                boolean fresh = draftAmountCents > 0L
                        && now >= Math.max(draftAt, confirmAt)
                        && (now - Math.max(draftAt, confirmAt)) <= MAX_AGE_MS;
                if (fresh && ((confirmSeen && bubbles > 0) || bubbles > preChatBubbleCount)) {
                    RedPacketEvent event = new RedPacketEvent(draftAmountCents, confirmAccountHint, draftRaw);
                    reset();
                    preChatBubbleCount = bubbles;
                    return event;
                }
                // LauncherUI 刚恢复的前 2.5 秒内允许等待聊天列表插入新红包气泡，不立刻清零草稿
                if (fresh) {
                    if (returnedToChatAt <= 0L) {
                        returnedToChatAt = now;
                        return null;
                    }
                    if (now - returnedToChatAt <= CHAT_SETTLE_MS) {
                        return null;
                    }
                }
                reset();
                preChatBubbleCount = bubbles;
                return null;
            }
            returnedToChatAt = 0L;
            if (ClassificationRules.isPaymentMethodPickerScreen(text)) {
                if (draftAmountCents > 0L) {
                    confirmAccountHint = "";
                }
                return null;
            }
            boolean isConfirmSheet = text.contains("微信红包")
                    && (text.contains("支付密码") || text.contains("请输入支付密码") || text.contains("使用密码")
                    || text.contains("指纹") || text.contains("面容") || text.contains("付款方式")
                    || text.contains("支付方式") || text.contains("确认支付"));
            if (isConfirmSheet) {
                ParsedPayment preview = PaymentParser.parsePaymentPreviewContext("com.tencent.mm", text, now);
                if (preview != null && preview.amountCents > 0) {
                    draftAmountCents = preview.amountCents;
                    confirmSeen = true;
                    confirmAt = now;
                    draftAt = now;
                    draftRaw = text;
                    String acc = ClassificationRules.inferAccount(text, "微信");
                    confirmAccountHint = "未确认账户".equals(acc) ? "" : acc;
                }
                return null;
            }
            boolean isComposePage = text.contains("塞钱进红包")
                    || (text.contains("发红包") && (text.contains("单个金额") || text.contains("总金额") || text.contains("拼手气红包")));
            if (isComposePage) {
                Long amt = PaymentParser.extractWechatRedPacketDraftAmount(text);
                if (amt != null && amt > 0) {
                    draftAmountCents = amt;
                    draftAt = now;
                    draftRaw = text;
                }
                // 若从支付确认页取消退回发红包编辑页，立刻清除 confirmSeen，防止按返回键回聊天时误触发
                confirmSeen = false;
                confirmAt = 0L;
                confirmAccountHint = "";
                return null;
            }
            return null;
        }

        private void reset() {
            draftAmountCents = 0L;
            draftAt = 0L;
            confirmAt = 0L;
            returnedToChatAt = 0L;
            confirmSeen = false;
            confirmAccountHint = "";
            draftRaw = "";
        }

        static boolean isWechatChatScreen(String raw) {
            return isWechatChatScreen(raw, "");
        }

        static boolean isWechatChatScreen(String raw, String className) {
            if (raw == null) return false;
            if (raw.contains("按住 说话") || raw.contains("切换到按住说话")
                    || raw.contains("切换到键盘") || raw.contains("更多功能按钮")) {
                return true;
            }
            return className != null && className.contains("LauncherUI")
                    && (raw.contains("表情") || raw.contains("发送") || raw.contains("语音"))
                    && !raw.contains("转账金额") && !raw.contains("塞钱进红包");
        }

        static int countOccurrences(String text, String needle) {
            int count = 0;
            int idx = 0;
            while ((idx = text.indexOf(needle, idx)) >= 0) {
                count++;
                idx += needle.length();
            }
            return count;
        }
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
                && (raw.contains("确认收款") || raw.contains("对方确认") || raw.contains("对方收款") || raw.contains("朋友收款"));
        boolean transferSubmitted = raw.contains("转账成功") || raw.contains("已发起转账")
                || raw.contains("转账已发起") || raw.contains("已转账") || raw.contains("将退还给你")
                || raw.contains("1天内朋友未确认") || raw.contains("24小时内朋友未确认");
        return waitingFriendAccept || transferSubmitted;
    }

    /**
     * 微信好友转账兜底状态机：
     * 结合系统 Activity 跳转信号（RemittanceUI / UIPageFragmentActivity -> LauncherUI）与聊天页新增转账气泡，
     * 即使 RemittanceUI / Kinda 密码弹窗完全受 FLAG_SECURE 隔离且跳过结果页直接回聊天，也能直接从新气泡提取实付金额，
     * 并保留 2.5 秒聊天列表渲染宽限期，彻底消除 LauncherUI 刚恢复时新气泡尚未渲染就被误判取消的竞态。
     */
    static final class FriendTransferTracker {
        static final long MAX_AGE_MS = 30_000L;
        static final long CHAT_SETTLE_MS = 2_500L;
        private static final Pattern CHAT_OUTGOING_BUBBLE_BEFORE = Pattern.compile(
                "(?:¥|￥)\\s*([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.([0-9]{1,2}))?[^¥￥]{0,24}(?:你发起了一笔转账|已发起转账|等待对方收款)");
        private static final Pattern CHAT_OUTGOING_BUBBLE_AFTER = Pattern.compile(
                "(?:你发起了一笔转账|已发起转账|等待对方收款)[^¥￥]{0,24}(?:¥|￥)\\s*([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.([0-9]{1,2}))?");

        static final class TransferEvent {
            final long amountCents;
            final String accountHint;
            final String recipient;
            final boolean cancelled;

            TransferEvent(long amountCents, String accountHint, String recipient, boolean cancelled) {
                this.amountCents = amountCents;
                this.accountHint = accountHint == null ? "" : accountHint;
                this.recipient = recipient == null ? "" : recipient;
                this.cancelled = cancelled;
            }
        }

        private List<Long> preChatBubbles = new ArrayList<>();
        private int preChatTransferCount = 0;
        private long sawTransferActivityAt = 0L;
        private long draftAmountCents = 0L;
        private long draftAt = 0L;
        private long confirmAt = 0L;
        private long returnedToChatAt = 0L;
        private boolean confirmSeen = false;
        private String confirmAccountHint = "";
        private String draftRecipient = "";

        void resetDraft() {
            sawTransferActivityAt = 0L;
            draftAmountCents = 0L;
            draftAt = 0L;
            confirmAt = 0L;
            returnedToChatAt = 0L;
            confirmSeen = false;
            confirmAccountHint = "";
            draftRecipient = "";
        }

        TransferEvent onWechatScreen(String raw, long now) {
            return onWechatScreen(raw, "", now);
        }

        TransferEvent onWechatScreen(String raw, String className, long now) {
            String cls = className == null ? "" : className;
            String text = raw == null ? "" : raw;
            if (cls.contains("Remittance") || cls.contains("UIPageFragmentActivity")) {
                sawTransferActivityAt = now;
                returnedToChatAt = 0L;
            }
            if (text.isEmpty()) return null;
            if (RedPacketTracker.isWechatChatScreen(text, cls)) {
                List<Long> curBubbles = extractOutgoingTransferBubbleAmounts(text);
                int bubbles = RedPacketTracker.countOccurrences(text, "你发起了一笔转账")
                        + RedPacketTracker.countOccurrences(text, "微信转账");
                long latestActiveAt = Math.max(sawTransferActivityAt, Math.max(draftAt, confirmAt));
                boolean hadSession = latestActiveAt > 0L;
                boolean fresh = hadSession && now >= latestActiveAt && (now - latestActiveAt) <= MAX_AGE_MS;

                boolean newBubbleDetected = curBubbles.size() > preChatBubbles.size()
                        || (!curBubbles.isEmpty() && !curBubbles.equals(preChatBubbles));
                long bubbleAmount = curBubbles.isEmpty() ? 0L : curBubbles.get(curBubbles.size() - 1);

                if (fresh) {
                    if (newBubbleDetected && (bubbleAmount > 0L || draftAmountCents > 0L)) {
                        long finalAmt = bubbleAmount > 0L ? bubbleAmount : draftAmountCents;
                        TransferEvent event = new TransferEvent(finalAmt, confirmAccountHint, draftRecipient, false);
                        resetDraft();
                        preChatBubbles = curBubbles;
                        preChatTransferCount = bubbles;
                        return event;
                    }
                    if (draftAmountCents > 0L && ((confirmSeen && bubbles > 0) || bubbles > preChatTransferCount)) {
                        TransferEvent event = new TransferEvent(draftAmountCents, confirmAccountHint, draftRecipient, false);
                        resetDraft();
                        preChatBubbles = curBubbles;
                        preChatTransferCount = bubbles;
                        return event;
                    }
                    // LauncherUI 刚切回的前 2.5 秒内保留状态，等待新转账气泡渲染进 RecyclerView
                    if (returnedToChatAt <= 0L) {
                        returnedToChatAt = now;
                        return null;
                    }
                    if (now - returnedToChatAt <= CHAT_SETTLE_MS) {
                        return null;
                    }
                }
                TransferEvent cancelEv = hadSession ? new TransferEvent(0L, "", "", true) : null;
                resetDraft();
                preChatBubbles = curBubbles;
                preChatTransferCount = bubbles;
                return cancelEv;
            }
            returnedToChatAt = 0L;
            if (ClassificationRules.isPaymentMethodPickerScreen(text)) {
                if (draftAmountCents > 0L) {
                    confirmAccountHint = "";
                }
                return null;
            }
            boolean isConfirmSheet = (text.contains("转账") || text.contains("向"))
                    && !text.contains("红包")
                    && (text.contains("支付密码") || text.contains("请输入支付密码") || text.contains("使用密码")
                    || text.contains("指纹") || text.contains("面容") || text.contains("付款方式")
                    || text.contains("支付方式") || text.contains("确认支付"));
            if (isConfirmSheet) {
                sawTransferActivityAt = now;
                ParsedPayment preview = PaymentParser.parsePaymentPreviewContext("com.tencent.mm", text, now);
                if (preview != null && preview.amountCents > 0) {
                    draftAmountCents = preview.amountCents;
                    confirmSeen = true;
                    confirmAt = now;
                    draftAt = now;
                    if (preview.merchant != null && !preview.merchant.isEmpty()) {
                        draftRecipient = preview.merchant;
                    }
                    String acc = ClassificationRules.inferAccount(text, "微信");
                    confirmAccountHint = "未确认账户".equals(acc) ? "" : acc;
                }
                return null;
            }
            boolean isComposePage = (text.contains("转账金额") || text.contains("添加转账说明") || text.contains("转账给")
                    || cls.contains("Remittance"))
                    && !text.contains("转账时间") && !text.contains("收款时间") && !text.contains("退还");
            if (isComposePage) {
                sawTransferActivityAt = now;
                ParsedPayment preview = PaymentParser.parsePaymentPreviewContext("com.tencent.mm", text, now);
                if (preview != null && preview.amountCents > 0) {
                    draftAmountCents = preview.amountCents;
                    draftAt = now;
                    if (preview.merchant != null && !preview.merchant.isEmpty()) {
                        draftRecipient = preview.merchant;
                    }
                }
                confirmSeen = false;
                confirmAt = 0L;
                confirmAccountHint = "";
                return null;
            }
            return null;
        }

        /**
         * 从微信聊天页提取“你发起了一笔转账”橙色气泡中的金额列表（严格排除“已被接收/已收款/已退还/已过期/请收款”）。
         */
        static List<Long> extractOutgoingTransferBubbleAmounts(String raw) {
            List<Long> amounts = new ArrayList<>();
            if (raw == null || raw.isEmpty()) return amounts;
            collectBubbleMatches(CHAT_OUTGOING_BUBBLE_BEFORE, raw, amounts);
            if (amounts.isEmpty()) {
                collectBubbleMatches(CHAT_OUTGOING_BUBBLE_AFTER, raw, amounts);
            }
            return amounts;
        }

        private static void collectBubbleMatches(Pattern pattern, String raw, List<Long> out) {
            Matcher m = pattern.matcher(raw);
            while (m.find()) {
                int start = Math.max(0, m.start() - 12);
                int end = Math.min(raw.length(), m.end() + 12);
                String window = raw.substring(start, end);
                if (window.contains("已收款") || window.contains("已被接收") || window.contains("已被领取")
                        || window.contains("已退还") || window.contains("已过期") || window.contains("请收款")) {
                    continue;
                }
                Long cents = PaymentParser.parseAmountGroups(m.group(1), m.group(2));
                if (cents != null && cents > 0) {
                    out.add(cents);
                }
            }
        }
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
