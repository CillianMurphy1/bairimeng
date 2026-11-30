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
            List<SmartPurposePredictor.PurposeSuggestion> suggestions = SmartPurposePredictor.predict(store, tx);
            for (int i = 0; i < Math.min(3, suggestions.size()); i++) {
                SmartPurposePredictor.PurposeSuggestion item = suggestions.get(i);
                Intent action = QuickConfirmReceiver.intentForSuggestion(context, tx.id, item.category, item.tag);
                PendingIntent confirm = PendingIntent.getBroadcast(context, smartNotificationId(tx.id), action,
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

        Intent intent = EditTransactionActivity.intentForPayment(context, payment);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                context,
                payment.notificationKey.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(context, CHANNEL_ID)
                : new Notification.Builder(context);
        String verb = "income".equals(payment.type) ? "到账" : "支付";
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
        builder.setFullScreenIntent(pendingIntent, true);
        try { manager.notify(payment.notificationKey.hashCode(), builder.build()); } catch (RuntimeException ignored) {}
    }

    static void showAutoSaved(Context context, Transaction transaction) {
        NotificationManager manager = ensureManager(context);
        if (manager == null) {
            return;
        }

        Intent intent = new Intent(context, SearchActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                context,
                ("saved:" + transaction.notificationKey).hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(context, CHANNEL_ID)
                : new Notification.Builder(context);
        String verb = "transfer".equals(transaction.type)
                ? "转账"
                : ("income".equals(transaction.type) ? "收入" : "支出");
        String accountText = transaction.accountName;
        if ("transfer".equals(transaction.type)
                && transaction.targetAccountName != null
                && transaction.targetAccountName.length() > 0) {
            accountText = transaction.accountName + " -> " + transaction.targetAccountName;
        }
        builder.setSmallIcon(R.drawable.ic_wallet_24)
                .setContentTitle(PrefsManager.getNotifyName(context))
                .setContentText("已自动记账：" + verb + " " + PaymentParser.formatMoney(transaction.amountCents)
                        + " 元 · " + accountText + " · " + transaction.category)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .setPriority(Notification.PRIORITY_HIGH);
        try { manager.notify(("saved:" + transaction.notificationKey).hashCode(), builder.build()); } catch (RuntimeException ignored) {}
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
