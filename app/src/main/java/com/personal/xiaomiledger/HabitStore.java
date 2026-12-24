package com.personal.xiaomiledger;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.ArrayList;
import java.util.List;

/** A habit belongs to one direction and one (category, tag) pair. */
final class HabitStore {
    private HabitStore() {}

    static final String CREATE = "CREATE TABLE IF NOT EXISTS smart_habits ("
            + "id INTEGER PRIMARY KEY AUTOINCREMENT, type TEXT NOT NULL,"
            + "merchant_key TEXT NOT NULL DEFAULT '', time_slot INTEGER NOT NULL DEFAULT -1,"
            + "amount_bucket INTEGER NOT NULL DEFAULT -1, category TEXT NOT NULL, purpose_tag TEXT NOT NULL,"
            + "hit_count INTEGER NOT NULL DEFAULT 1, last_used_at INTEGER NOT NULL DEFAULT 0,"
            + "UNIQUE(type, merchant_key, time_slot, amount_bucket, category, purpose_tag))";

    // Retain ambiguous legacy rows for inspection, but don't use them to auto-confirm in either direction.
    static final String COPY_LEGACY = "INSERT INTO smart_habits "
            + "(id, type, merchant_key, time_slot, amount_bucket, category, purpose_tag, hit_count, last_used_at) "
            + "SELECT h.id, CASE WHEN h.purpose_tag='退款' THEN 'refund' ELSE COALESCE(("
            + "SELECT MIN(c.type) FROM categories c WHERE c.name=h.category AND c.type IN ('expense','income') "
            + "GROUP BY c.name HAVING COUNT(DISTINCT c.type)=1), '') END, "
            + "h.merchant_key, h.time_slot, h.amount_bucket, h.category, h.purpose_tag, h.hit_count, h.last_used_at "
            + "FROM smart_habits_legacy h";

    static void upgrade(SQLiteDatabase db) {
        // SQLiteOpenHelper wraps the entire upgrade in one transaction.
        db.execSQL("ALTER TABLE smart_habits RENAME TO smart_habits_legacy");
        db.execSQL(CREATE);
        db.execSQL(COPY_LEGACY);
        db.execSQL("DROP TABLE smart_habits_legacy");
    }

    static List<TransactionStore.SmartHabit> query(SQLiteDatabase db, String where, String[] args, String limit) {
        List<TransactionStore.SmartHabit> result = new ArrayList<>();
        try (Cursor cursor = db.query("smart_habits", null, where, args, null, null,
                "hit_count DESC, last_used_at DESC, id DESC", limit)) {
            while (cursor.moveToNext()) {
                TransactionStore.SmartHabit habit = new TransactionStore.SmartHabit();
                habit.id = cursor.getLong(cursor.getColumnIndexOrThrow("id"));
                habit.type = cursor.getString(cursor.getColumnIndexOrThrow("type"));
                habit.merchantKey = cursor.getString(cursor.getColumnIndexOrThrow("merchant_key"));
                habit.timeSlot = cursor.getInt(cursor.getColumnIndexOrThrow("time_slot"));
                habit.amountBucket = cursor.getInt(cursor.getColumnIndexOrThrow("amount_bucket"));
                habit.category = cursor.getString(cursor.getColumnIndexOrThrow("category"));
                habit.purposeTag = cursor.getString(cursor.getColumnIndexOrThrow("purpose_tag"));
                habit.hitCount = cursor.getInt(cursor.getColumnIndexOrThrow("hit_count"));
                habit.lastUsedAt = cursor.getLong(cursor.getColumnIndexOrThrow("last_used_at"));
                result.add(habit);
            }
        }
        return result;
    }

    static boolean shouldLearn(Transaction previous, Transaction tx) {
        if (tx == null || tx.amountCents <= 0 || (!"expense".equals(tx.type) && !"income".equals(tx.type))
                || TransactionStore.isGoldProfitTransaction(tx) || TransactionStore.GOLD_PROFIT_CATEGORY.equals(tx.category)
                || !SmartPurposePredictor.hasExplicitMerchant(tx.merchant, tx.sourceApp)
                || Purpose.clean(tx.category).isEmpty() || ("其它".equals(tx.category) && !Purpose.of(tx).isDetail())
                || ("手动".equals(tx.sourceApp) && tx.merchant.equals(tx.category))) return false;
        return previous == null || previous.confirmStatus == Transaction.CONFIRM_PENDING
                || !tx.type.equals(previous.type) || !Purpose.of(tx).equals(Purpose.of(previous));
    }

    static void learn(SQLiteDatabase db, Transaction tx) {
        String key = TransactionStore.normalizeMerchantKey(tx.merchant, tx.sourceApp);
        if (key.isEmpty()) return;
        long now = System.currentTimeMillis();
        int slot = TransactionStore.computeTimeSlot(tx.occurredAt > 0 ? tx.occurredAt : now);
        int bucket = TransactionStore.computeAmountBucket(tx.amountCents);
        Purpose purpose = Purpose.of(tx);
        ContentValues values = new ContentValues();
        values.put("type", tx.type);
        values.put("merchant_key", key);
        values.put("time_slot", slot);
        values.put("amount_bucket", bucket);
        values.put("category", purpose.category);
        values.put("purpose_tag", purpose.tag);
        values.put("last_used_at", now);
        if (db.insertWithOnConflict("smart_habits", null, values, SQLiteDatabase.CONFLICT_IGNORE) == -1L) {
            db.execSQL("UPDATE smart_habits SET hit_count=hit_count+1, last_used_at=? "
                    + "WHERE type=? AND merchant_key=? AND time_slot=? AND amount_bucket=? AND category=? AND purpose_tag=?",
                    new Object[]{now, tx.type, key, slot, bucket, purpose.category, purpose.tag});
        }
    }
}
