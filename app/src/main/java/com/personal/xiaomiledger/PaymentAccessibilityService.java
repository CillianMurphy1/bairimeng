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
import android.view.accessibility.AccessibilityWindowInfo;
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
    private static final Pattern REFUND_TIME_PATTERN = Pattern.compile(
            "(?:退款时间|退还时间|到账时间|退回时间)[:：\\s]*(\\d{4}[-年/]\\d{1,2}[-月/]\\d{1,2}[^\\n]{0,12})");
    private static final long UNIONPAY_FRESH_DETAIL_WINDOW_MS = 90_000L;
    private static final long REFUND_DETAIL_WINDOW_MS = 48L * 3600L * 1000L;
    private static volatile PaymentAccessibilityService activeService;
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
                && eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return;
        String pkg = event.getPackageName().toString();
        if (!TARGET_PACKAGES.contains(pkg)) return;
        String pkgSourceLabel = PaymentParser.sourceNameForPackage(pkg);
        if (SmartRuleStore.isBlockedSource(this, pkg, pkgSourceLabel)) return;
        AccessibilityNodeInfo root = findWindowRootForPackage(pkg);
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
        if ("com.tencent.mm".equals(pkg)) {
            RedPacketTracker.RedPacketEvent redPacketEvent = redPacketTracker.onWechatScreen(raw, now);
            if (redPacketEvent != null) {
                dispatchWechatTrackedExpense(redPacketEvent.amountCents, redPacketEvent.accountHint,
                        "微信红包", "微信发红包", "redpacket", now);
                return;
            }
            FriendTransferTracker.TransferEvent transferEvent = friendTransferTracker.onWechatScreen(raw, now);
            if (transferEvent != null) {
                if (transferEvent.cancelled) {
                    PaymentContextStore.clearUnconfirmedDraft(this, "微信");
                } else {
                    dispatchWechatTrackedExpense(transferEvent.amountCents, transferEvent.accountHint,
                            transferEvent.recipient, "微信转账", "transfer", now);
                    return;
                }
            }
        }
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

    /**
     * 当澎湃/Android 系统指纹或面容验证弹窗浮在微信支付确认窗之上时，getRootInActiveWindow()
     * 返回的是 com.android.systemui；回退遍历 getWindows() 可继续读取被遮挡的微信付款方式与金额。
     */
    private AccessibilityNodeInfo findWindowRootForPackage(String pkg) {
        AccessibilityNodeInfo active = getRootInActiveWindow();
        if (active != null) {
            if (active.getPackageName() == null || pkg.contentEquals(active.getPackageName())) {
                return active;
            }
            active.recycle();
        }
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows == null) return null;
        for (AccessibilityWindowInfo win : windows) {
            if (win == null) continue;
            AccessibilityNodeInfo winRoot = win.getRoot();
            if (winRoot == null) continue;
            if (winRoot.getPackageName() != null && pkg.contentEquals(winRoot.getPackageName())) {
                return winRoot;
            }
            winRoot.recycle();
        }
        return null;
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
        boolean wechatRefundDetail = "com.tencent.mm".equals(pkg)
                && looksLikeWechatRefundResult(raw, System.currentTimeMillis());
        if (!paymentDone && !transferDone && !freshUnionPayDetail && !wechatFriendTransfer && !wechatRefundDetail) {
            return false;
        }
        boolean hasCurrencyOrAmount = containsAny(raw, "¥", "￥", "元", "人民币", "RMB", "CNY")
                || "com.taobao.taobao".equals(pkg)
                || ("com.unionpay".equals(pkg) && raw.matches(".*\\d+\\.\\d{2}.*"))
                || (wechatFriendTransfer && raw.matches(".*\\d+\\.\\d{2}.*"))
                || (transferDone && raw.matches(".*\\d+(?:\\.\\d{1,2})?.*"));
        return hasCurrencyOrAmount && !containsAny(raw, "验证码", "登录", "密码", "银行卡号");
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
        static final long MAX_AGE_MS = 25_000L;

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
        private boolean confirmSeen = false;
        private String confirmAccountHint = "";
        private String draftRaw = "";

        RedPacketEvent onWechatScreen(String raw, long now) {
            if (raw == null || raw.isEmpty()) return null;
            if (isWechatChatScreen(raw)) {
                int bubbles = countOccurrences(raw, "微信红包");
                RedPacketEvent event = null;
                boolean fresh = draftAmountCents > 0L
                        && now >= Math.max(draftAt, confirmAt)
                        && (now - Math.max(draftAt, confirmAt)) <= MAX_AGE_MS;
                if (fresh && ((confirmSeen && bubbles > 0) || bubbles > preChatBubbleCount)) {
                    event = new RedPacketEvent(draftAmountCents, confirmAccountHint, draftRaw);
                }
                draftAmountCents = 0L;
                draftAt = 0L;
                confirmAt = 0L;
                confirmSeen = false;
                confirmAccountHint = "";
                draftRaw = "";
                preChatBubbleCount = bubbles;
                return event;
            }
            if (ClassificationRules.isPaymentMethodPickerScreen(raw)) {
                if (draftAmountCents > 0L) {
                    confirmAccountHint = "";
                }
                return null;
            }
            boolean isConfirmSheet = raw.contains("微信红包")
                    && (raw.contains("支付密码") || raw.contains("请输入支付密码") || raw.contains("使用密码")
                    || raw.contains("指纹") || raw.contains("面容") || raw.contains("付款方式")
                    || raw.contains("支付方式") || raw.contains("确认支付"));
            if (isConfirmSheet) {
                ParsedPayment preview = PaymentParser.parsePaymentPreviewContext("com.tencent.mm", raw, now);
                if (preview != null && preview.amountCents > 0) {
                    draftAmountCents = preview.amountCents;
                    confirmSeen = true;
                    confirmAt = now;
                    draftAt = now;
                    draftRaw = raw;
                    String acc = ClassificationRules.inferAccount(raw, "微信");
                    confirmAccountHint = "未确认账户".equals(acc) ? "" : acc;
                }
                return null;
            }
            boolean isComposePage = raw.contains("塞钱进红包")
                    || (raw.contains("发红包") && (raw.contains("单个金额") || raw.contains("总金额") || raw.contains("拼手气红包")));
            if (isComposePage) {
                Long amt = PaymentParser.extractWechatRedPacketDraftAmount(raw);
                if (amt != null && amt > 0) {
                    draftAmountCents = amt;
                    draftAt = now;
                    draftRaw = raw;
                }
                // 若从支付确认页取消退回发红包编辑页，立刻清除 confirmSeen，防止按返回键回聊天时误触发
                confirmSeen = false;
                confirmAt = 0L;
                confirmAccountHint = "";
                return null;
            }
            return null;
        }

        private static boolean isWechatChatScreen(String raw) {
            return raw.contains("按住 说话") || raw.contains("切换到按住说话") || raw.contains("更多功能按钮");
        }

        private static int countOccurrences(String text, String needle) {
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
     * 应对部分微信 8.0.x 版本转账认证后跳过“待XX确认收款”结果页直接退回聊天窗口、
     * 或密码弹窗被 FLAG_SECURE 屏蔽的情况；并在用户取消转账退回聊天页时主动清空草稿防串账。
     */
    static final class FriendTransferTracker {
        static final long MAX_AGE_MS = 25_000L;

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

        private int preChatTransferCount = 0;
        private long draftAmountCents = 0L;
        private long draftAt = 0L;
        private long confirmAt = 0L;
        private boolean confirmSeen = false;
        private String confirmAccountHint = "";
        private String draftRecipient = "";

        void resetDraft() {
            draftAmountCents = 0L;
            draftAt = 0L;
            confirmAt = 0L;
            confirmSeen = false;
            confirmAccountHint = "";
            draftRecipient = "";
        }

        TransferEvent onWechatScreen(String raw, long now) {
            if (raw == null || raw.isEmpty()) return null;
            if (RedPacketTracker.isWechatChatScreen(raw)) {
                int bubbles = RedPacketTracker.countOccurrences(raw, "你发起了一笔转账")
                        + RedPacketTracker.countOccurrences(raw, "微信转账");
                TransferEvent event = null;
                boolean hadDraft = draftAmountCents > 0L;
                boolean fresh = hadDraft
                        && now >= Math.max(draftAt, confirmAt)
                        && (now - Math.max(draftAt, confirmAt)) <= MAX_AGE_MS;
                if (fresh && ((confirmSeen && bubbles > 0) || bubbles > preChatTransferCount)) {
                    event = new TransferEvent(draftAmountCents, confirmAccountHint, draftRecipient, false);
                } else if (hadDraft) {
                    event = new TransferEvent(0L, "", "", true);
                }
                resetDraft();
                preChatTransferCount = bubbles;
                return event;
            }
            if (ClassificationRules.isPaymentMethodPickerScreen(raw)) {
                if (draftAmountCents > 0L) {
                    confirmAccountHint = "";
                }
                return null;
            }
            boolean isConfirmSheet = (raw.contains("转账") || raw.contains("向"))
                    && !raw.contains("红包")
                    && (raw.contains("支付密码") || raw.contains("请输入支付密码") || raw.contains("使用密码")
                    || raw.contains("指纹") || raw.contains("面容") || raw.contains("付款方式")
                    || raw.contains("支付方式") || raw.contains("确认支付"));
            if (isConfirmSheet) {
                ParsedPayment preview = PaymentParser.parsePaymentPreviewContext("com.tencent.mm", raw, now);
                if (preview != null && preview.amountCents > 0) {
                    draftAmountCents = preview.amountCents;
                    confirmSeen = true;
                    confirmAt = now;
                    draftAt = now;
                    if (preview.merchant != null && !preview.merchant.isEmpty()) {
                        draftRecipient = preview.merchant;
                    }
                    String acc = ClassificationRules.inferAccount(raw, "微信");
                    confirmAccountHint = "未确认账户".equals(acc) ? "" : acc;
                }
                return null;
            }
            boolean isComposePage = (raw.contains("转账金额") || raw.contains("添加转账说明") || raw.contains("转账给"))
                    && !raw.contains("转账时间") && !raw.contains("收款时间") && !raw.contains("退还");
            if (isComposePage) {
                ParsedPayment preview = PaymentParser.parsePaymentPreviewContext("com.tencent.mm", raw, now);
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
