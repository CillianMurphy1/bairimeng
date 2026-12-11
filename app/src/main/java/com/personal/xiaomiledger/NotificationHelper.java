package com.personal.xiaomiledger;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.net.Uri;
import java.util.List;

final class NotificationHelper {
    private static final String CHANNEL_ID = "anjin_ledger_reminder_v1";

    private NotificationHelper() {
    }

    static int smartNotificationId(long transactionId) {
        return ("smart:" + transactionId).hashCode();
    }

    static void showSmartConfirm(Context context, TransactionStore store, Transaction tx) {
        if (tx == null || tx.id <= 0 || tx.confirmStatus != Transaction.CONFIRM_PENDING) return;
        try {
            NotificationManager manager = ensureManager(context);
            if (manager == null) return;
            Intent intent = QuickConfirmActivity.intentForTransaction(context, tx.id);
            intent.setData(Uri.parse("ledger://confirm/" + tx.id));
            PendingIntent content = PendingIntent.getActivity(context, smartNotificationId(tx.id), intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder builder = new Notification.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_wallet_24)
                    .setContentTitle("已入账 · " + PaymentParser.formatMoney(tx.amountCents) + " 元，确认用途")
                    .setContentText(tx.accountName + " · " + (tx.merchant == null || tx.merchant.isEmpty()
                            ? tx.sourceApp : tx.merchant) + " · 点击选择用途")
                    .setContentIntent(content)
                    .setAutoCancel(false)
                    .setOnlyAlertOnce(true)
                    .setCategory(Notification.CATEGORY_REMINDER)
                    .setPriority(Notification.PRIORITY_HIGH)
                    .setDefaults(Notification.DEFAULT_ALL);
            List<SmartPurposePredictor.PurposeSuggestion> suggestions = SmartPurposePredictor.predict(context, store, tx);
            for (int i = 0; i < Math.min(3, suggestions.size()); i++) {
                SmartPurposePredictor.PurposeSuggestion item = suggestions.get(i);
                Intent action = QuickConfirmReceiver.intentForSuggestion(context, tx.id, item.category, item.tag);
                PendingIntent confirm = PendingIntent.getBroadcast(context, smartNotificationId(tx.id) * 31 + i + 1, action,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                builder.addAction(new Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(context, R.drawable.ic_wallet_24),
                        item.emoji + " " + item.tag, confirm).build());
            }
            manager.notify(smartNotificationId(tx.id), builder.build());
        } catch (RuntimeException ignored) {
            // Notifications may be denied; the bill is already durable and the overlay is independent.
        }
    }

    static void cancelSmartConfirm(Context context, Transaction tx) {
        if (tx == null) return;
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        manager.cancel(smartNotificationId(tx.id));
        manager.cancel((int) (tx.id & 0x7fffffff));
        if (tx.notificationKey != null) {
            manager.cancel(tx.notificationKey.hashCode());
            manager.cancel(("saved:" + tx.notificationKey).hashCode());
        }
    }

    static void showPending(Context context, ParsedPayment payment) {
        NotificationManager manager = ensureManager(context);
        if (manager == null) {
            return;
        }

        if (payment == null) {
            return;
        }
        String key = payment.notificationKey == null ? ("pending:" + payment.occurredAt) : payment.notificationKey;
        int notifyId = key.hashCode();
        Intent intent = EditTransactionActivity.intentForPayment(context, payment);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                context,
                notifyId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(context, CHANNEL_ID)
                : new Notification.Builder(context);
        String verb = "refund".equals(payment.type) ? "退款"
                : ("income".equals(payment.type) ? "到账" : "支付");
        String amountText = payment.amountCents > 0
                ? PaymentParser.formatMoney(payment.amountCents) + " 元"
                : "金额待填写";
        builder.setSmallIcon(R.drawable.ic_wallet_24)
                .setContentTitle(PrefsManager.getNotifyName(context))
                .setContentText("发现一笔" + verb + "，待确认 · " + payment.sourceApp + " · " + amountText)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setPriority(Notification.PRIORITY_HIGH)
                .setDefaults(Notification.DEFAULT_ALL);
        try { manager.notify(notifyId, builder.build()); } catch (RuntimeException ignored) {}
    }

    static void cancelPending(Context context, String notificationKey) {
        if (context == null || notificationKey == null || notificationKey.isEmpty()) return;
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        try {
            manager.cancel(notificationKey.hashCode());
        } catch (RuntimeException ignored) {}
    }

    static void showAutoSaved(Context context, Transaction transaction) {
        showAutoSaved(context, transaction, null);
    }

    static void showAutoSaved(Context context, Transaction transaction, String extraHint) {
        if (transaction == null) {
            return;
        }
        NotificationManager manager = ensureManager(context);
        if (manager == null) {
            return;
        }

        String key = transaction.notificationKey == null ? String.valueOf(transaction.id) : transaction.notificationKey;
        int notifyId = ("saved:" + key).hashCode();
        Intent intent = transaction.id > 0
                ? EditTransactionActivity.intentForTransaction(context, transaction.id)
                : new Intent(context, SearchActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                context,
                notifyId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(context, CHANNEL_ID)
                : new Notification.Builder(context);
        String verb = "transfer".equals(transaction.type)
                ? "转账"
                : ("refund".equals(transaction.type) ? "退款"
                : ("income".equals(transaction.type) ? "收入" : "支出"));
        String accountText = transaction.accountName;
        if ("transfer".equals(transaction.type)
                && transaction.targetAccountName != null
                && transaction.targetAccountName.length() > 0) {
            accountText = transaction.accountName + " -> " + transaction.targetAccountName;
        }
        String label = (transaction.confirmTag != null && !transaction.confirmTag.isEmpty())
                ? transaction.confirmTag : transaction.category;
        String text = "已自动记账：" + verb + " " + TransactionStore.formatMoneySigned(transaction.amountCents)
                + " 元 · " + accountText + " · " + label;
        if (extraHint != null && !extraHint.trim().isEmpty()) {
            text = text + " · " + extraHint.trim();
        }
        builder.setSmallIcon(R.drawable.ic_wallet_24)
                .setContentTitle(PrefsManager.getNotifyName(context) + "（点此可修改）")
                .setContentText(text)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .setPriority(Notification.PRIORITY_HIGH);
        try { manager.notify(notifyId, builder.build()); } catch (RuntimeException ignored) {}
    }

    static void showBudgetAlert(Context context, String title, String detail) {
        if (context == null || title == null || detail == null) return;
        NotificationManager manager = ensureManager(context);
        if (manager == null) return;
        int notifyId = ("budget:" + title).hashCode();
        Intent intent = new Intent(context, BudgetActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                context, notifyId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(context, CHANNEL_ID)
                : new Notification.Builder(context);
        builder.setSmallIcon(R.drawable.ic_wallet_24)
                .setContentTitle(title)
                .setContentText(detail)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setPriority(Notification.PRIORITY_HIGH);
        try { manager.notify(notifyId, builder.build()); } catch (RuntimeException ignored) {}
    }

    private static NotificationManager ensureManager(Context context) {
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) {
            return null;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            String channelName = PrefsManager.getNotifyName(context);
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    channelName,
                    NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("白日夢自动记账提醒");
            manager.createNotificationChannel(channel);
        }
        return manager;
    }
}
