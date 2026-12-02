package com.personal.xiaomiledger;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

final class TransactionStore extends SQLiteOpenHelper {
    private static final String DB_NAME = "personal_ledger.db";
    private static final int DB_VERSION = 11;
    private static final String TOTAL_BUDGET_CATEGORY = "\u603b\u9884\u7b97";
    private static final String INVESTMENT_FUND_ACCOUNT = "京东基金";
    private static final String INVESTMENT_GOLD_ACCOUNT = "黄金交易池";
    private static final String LEGACY_GOLD_ACCOUNT = "京东黄金";
    private static final String ZHESHANG_BANK_ACCOUNT = "浙商银行";
    private static final String DEFAULT_GOLD_SKU = "1961543816";

    static final class GoldTradeResult {
        long transactionId;
        boolean success;
        boolean duplicate;
        double grams;
        String errorMessage;

        static GoldTradeResult ok(long txId, double grams) {
            GoldTradeResult r = new GoldTradeResult();
            r.transactionId = txId;
            r.success = true;
            r.grams = grams;
            return r;
        }

        static GoldTradeResult dup(long txId, double grams) {
            GoldTradeResult r = new GoldTradeResult();
            r.transactionId = txId;
            r.success = true;
            r.duplicate = true;
            r.grams = grams;
            return r;
        }

        static GoldTradeResult error(String msg) {
            GoldTradeResult r = new GoldTradeResult();
            r.errorMessage = msg == null ? "黄金交易处理失败" : msg;
            return r;
        }
    }

    static final class GoldLot {
        long id;
        long holdingId;
        double grams;
        double unitPrice;
        long boughtAt;
        String note;

        GoldLot() {
        }

        GoldLot(double grams, double unitPrice, long boughtAt, String note) {
            this.grams = grams;
            this.unitPrice = unitPrice;
            this.boughtAt = boughtAt;
            this.note = note == null ? "" : note;
        }
    }

    TransactionStore(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.beginTransaction();
        try {
            createAll(db);
            seedDefaultBook(db);
            seedDefaultAccounts(db);
            seedDefaultCategories(db);
            seedDefaultInvestments(db);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            createAll(db);
            seedDefaultBook(db);
            seedDefaultAccounts(db);
            seedDefaultCategories(db);
        }
        if (oldVersion < 3) {
            createAll(db);
            safeAddColumn(db, "transactions", "target_account TEXT");
            safeAddColumn(db, "transactions", "tags TEXT");
            safeAddColumn(db, "transactions", "book_id INTEGER NOT NULL DEFAULT 1");
            safeAddColumn(db, "transactions", "is_reimbursement INTEGER NOT NULL DEFAULT 0");
            safeAddColumn(db, "transactions", "refund_original_id INTEGER NOT NULL DEFAULT 0");
            safeAddColumn(db, "transactions", "updated_at INTEGER NOT NULL DEFAULT 0");
            safeAddColumn(db, "accounts", "account_type TEXT NOT NULL DEFAULT 'asset'");
            safeAddColumn(db, "accounts", "currency TEXT NOT NULL DEFAULT 'CNY'");
            safeAddColumn(db, "accounts", "include_in_total INTEGER NOT NULL DEFAULT 1");
            safeAddColumn(db, "accounts", "credit_limit_cents INTEGER NOT NULL DEFAULT 0");
            safeAddColumn(db, "accounts", "bill_date INTEGER NOT NULL DEFAULT 0");
            safeAddColumn(db, "accounts", "due_date INTEGER NOT NULL DEFAULT 0");
            seedDefaultBook(db);
            seedDefaultCategories(db);
        }
        if (oldVersion < 4) {
            createAll(db);
            safeAddColumn(db, "accounts", "is_active INTEGER NOT NULL DEFAULT 1");
        }
        if (oldVersion < 5) {
            seedDefaultAccounts(db);
        }
        if (oldVersion < 6) {
            seedDefaultAccounts(db);
        }
        if (oldVersion < 7) {
            db.beginTransaction();
            try {
                createAll(db);
                safeAddColumn(db, "transactions", "confirm_status INTEGER NOT NULL DEFAULT 1");
                safeAddColumn(db, "transactions", "confirm_tag TEXT NOT NULL DEFAULT ''");
                safeAddColumn(db, "transactions", "confirmed_at INTEGER NOT NULL DEFAULT 0");
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_tx_confirm ON transactions(confirm_status, occurred_at DESC)");
                createSmartHabits(db);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }
        if (oldVersion < 8) {
            db.beginTransaction();
            try {
                createAll(db);
                createInvestmentHoldings(db);
                seedDefaultInvestments(db);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }
        if (oldVersion < 9) {
            db.beginTransaction();
            try {
                createGoldTrades(db);
                safeAddColumn(db, "gold_trades", "prev_avg_cost REAL NOT NULL DEFAULT 0");
                safeAddColumn(db, "gold_trades", "matched_sources TEXT NOT NULL DEFAULT ''");
                safeAddColumn(db, "investment_holdings", "base_quantity REAL NOT NULL DEFAULT -1");
                safeAddColumn(db, "investment_holdings", "base_avg_cost REAL NOT NULL DEFAULT -1");
                safeAddColumn(db, "auto_record_logs", "tx_id INTEGER NOT NULL DEFAULT 0");
                safeAddColumn(db, "auto_record_logs", "account_name TEXT NOT NULL DEFAULT ''");
                safeAddColumn(db, "auto_record_logs", "dedupe_key TEXT NOT NULL DEFAULT ''");
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_auto_logs_tx_id ON auto_record_logs(tx_id)");
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }
        if (oldVersion < 10) {
            db.beginTransaction();
            try {
                safeAddColumn(db, "investment_holdings", "base_trade_id INTEGER NOT NULL DEFAULT 0");
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }
        if (oldVersion < 11) {
            db.beginTransaction();
            try {
                createGoldLots(db);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }
    }

    private void createAll(SQLiteDatabase db) {
        createTransactions(db);
        createAccounts(db);
        createBooks(db);
        createCategories(db);
        createBudgets(db);
        createAutoLogs(db);
        createSmartHabits(db);
        createInvestmentHoldings(db);
        createGoldTrades(db);
        createGoldLots(db);
    }

    private void createTransactions(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS transactions (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "type TEXT NOT NULL," +
                "amount_cents INTEGER NOT NULL," +
                "source_app TEXT," +
                "account_name TEXT," +
                "target_account TEXT," +
                "category TEXT," +
                "merchant TEXT," +
                "note TEXT," +
                "tags TEXT," +
                "raw_text TEXT," +
                "notification_key TEXT UNIQUE," +
                "book_id INTEGER NOT NULL DEFAULT 1," +
                "is_reimbursement INTEGER NOT NULL DEFAULT 0," +
                "refund_original_id INTEGER NOT NULL DEFAULT 0," +
                "occurred_at INTEGER NOT NULL," +
                "created_at INTEGER NOT NULL," +
                "updated_at INTEGER NOT NULL DEFAULT 0," +
                "confirm_status INTEGER NOT NULL DEFAULT 1," +
                "confirm_tag TEXT NOT NULL DEFAULT ''," +
                "confirmed_at INTEGER NOT NULL DEFAULT 0" +
                ")");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_occurred_at ON transactions(occurred_at DESC)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_category ON transactions(category)");
        try {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_tx_confirm ON transactions(confirm_status, occurred_at DESC)");
        } catch (RuntimeException ignored) {
        }
    }

    private void createAccounts(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS accounts (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "name TEXT NOT NULL UNIQUE," +
                "kind TEXT NOT NULL," +
                "account_type TEXT NOT NULL DEFAULT 'asset'," +
                "currency TEXT NOT NULL DEFAULT 'CNY'," +
                "include_in_total INTEGER NOT NULL DEFAULT 1," +
                "is_active INTEGER NOT NULL DEFAULT 1," +
                "balance_cents INTEGER NOT NULL DEFAULT 0," +
                "credit_limit_cents INTEGER NOT NULL DEFAULT 0," +
                "bill_date INTEGER NOT NULL DEFAULT 0," +
                "due_date INTEGER NOT NULL DEFAULT 0," +
                "sort_order INTEGER NOT NULL DEFAULT 0," +
                "created_at INTEGER NOT NULL" +
                ")");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_accounts_sort ON accounts(sort_order ASC, id ASC)");
    }

    private void createBooks(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS books (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "name TEXT NOT NULL UNIQUE," +
                "is_default INTEGER NOT NULL DEFAULT 0," +
                "created_at INTEGER NOT NULL" +
                ")");
    }

    private void createCategories(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS categories (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "name TEXT NOT NULL," +
                "type TEXT NOT NULL," +
                "parent_name TEXT," +
                "icon TEXT," +
                "sort_order INTEGER NOT NULL DEFAULT 0," +
                "is_active INTEGER NOT NULL DEFAULT 1," +
                "UNIQUE(name, type)" +
                ")");
    }

    private void createBudgets(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS budgets (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "period TEXT NOT NULL," +
                "category TEXT," +
                "amount_cents INTEGER NOT NULL," +
                "start_at INTEGER NOT NULL," +
                "end_at INTEGER NOT NULL," +
                "alert_threshold INTEGER NOT NULL DEFAULT 80," +
                "UNIQUE(period, category, start_at, end_at)" +
                ")");
    }

    private void createAutoLogs(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS auto_record_logs (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "status TEXT NOT NULL," +
                "source_app TEXT," +
                "raw_text TEXT," +
                "message TEXT," +
                "amount_cents INTEGER NOT NULL DEFAULT 0," +
                "created_at INTEGER NOT NULL," +
                "tx_id INTEGER NOT NULL DEFAULT 0," +
                "account_name TEXT NOT NULL DEFAULT ''," +
                "dedupe_key TEXT NOT NULL DEFAULT ''" +
                ")");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_auto_logs_created ON auto_record_logs(created_at DESC)");
        try {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_auto_logs_tx_id ON auto_record_logs(tx_id)");
        } catch (RuntimeException ignored) {
        }
    }

    private void createGoldTrades(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS gold_trades (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "tx_id INTEGER NOT NULL UNIQUE," +
                "holding_id INTEGER NOT NULL," +
                "direction TEXT NOT NULL," +
                "grams REAL NOT NULL," +
                "unit_price_cents INTEGER NOT NULL DEFAULT 0," +
                "amount_cents INTEGER NOT NULL DEFAULT 0," +
                "prev_avg_cost REAL NOT NULL DEFAULT 0," +
                "occurred_at INTEGER NOT NULL DEFAULT 0," +
                "dedupe_key TEXT NOT NULL UNIQUE," +
                "source_app TEXT NOT NULL DEFAULT ''," +
                "matched_sources TEXT NOT NULL DEFAULT ''," +
                "created_at INTEGER NOT NULL DEFAULT 0" +
                ")");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_gold_trades_match ON gold_trades(direction, amount_cents, occurred_at DESC)");
    }

    private void createSmartHabits(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS smart_habits (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "merchant_key TEXT NOT NULL DEFAULT ''," +
                "time_slot INTEGER NOT NULL DEFAULT -1," +
                "amount_bucket INTEGER NOT NULL DEFAULT -1," +
                "category TEXT NOT NULL," +
                "purpose_tag TEXT NOT NULL," +
                "hit_count INTEGER NOT NULL DEFAULT 1," +
                "last_used_at INTEGER NOT NULL DEFAULT 0," +
                "UNIQUE(merchant_key, time_slot, amount_bucket, purpose_tag)" +
                ")");
    }

    private void createInvestmentHoldings(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS investment_holdings (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "asset_type TEXT NOT NULL," +
                "code TEXT NOT NULL," +
                "name TEXT NOT NULL," +
                "quantity REAL NOT NULL," +
                "avg_cost REAL NOT NULL," +
                "base_quantity REAL NOT NULL DEFAULT -1," +
                "base_avg_cost REAL NOT NULL DEFAULT -1," +
                "base_trade_id INTEGER NOT NULL DEFAULT 0," +
                "fee_rate REAL NOT NULL DEFAULT 0," +
                "last_price REAL NOT NULL DEFAULT 0," +
                "daily_change_pct REAL NOT NULL DEFAULT 0," +
                "price_date TEXT NOT NULL DEFAULT ''," +
                "updated_at INTEGER NOT NULL DEFAULT 0" +
                ")");
    }

    private void createGoldLots(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS gold_lots (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "holding_id INTEGER NOT NULL," +
                "grams REAL NOT NULL," +
                "unit_price REAL NOT NULL," +
                "bought_at INTEGER NOT NULL DEFAULT 0," +
                "note TEXT NOT NULL DEFAULT ''," +
                "created_at INTEGER NOT NULL DEFAULT 0" +
                ")");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_gold_lots_holding ON gold_lots(holding_id, unit_price ASC, bought_at ASC)");
    }

    private void safeAddColumn(SQLiteDatabase db, String table, String columnSql) {
        try {
            db.execSQL("ALTER TABLE " + table + " ADD COLUMN " + columnSql);
        } catch (RuntimeException ignored) {
        }
    }

    private void seedDefaultBook(SQLiteDatabase db) {
        ContentValues values = new ContentValues();
        values.put("name", "日常账本");
        values.put("is_default", 1);
        values.put("created_at", System.currentTimeMillis());
        db.insertWithOnConflict("books", null, values, SQLiteDatabase.CONFLICT_IGNORE);
    }

    private void seedDefaultAccounts(SQLiteDatabase db) {
        String[][] rows = new String[][]{
                {"中国银行", "银行卡"},
                {"交通银行", "银行卡"},
                {"招商银行", "银行卡"},
                {"浙商银行", "银行卡"},
                {"微信零钱", "虚拟账户"},
                {"支付宝余额", "虚拟账户"},
                {"京东金融", "投资账户"},
                {"长安通互联互通卡", "交通卡"}
        };
        for (int i = 0; i < rows.length; i++) {
            ContentValues values = new ContentValues();
            values.put("name", rows[i][0]);
            values.put("kind", "asset");
            values.put("account_type", rows[i][1]);
            values.put("currency", "CNY");
            values.put("include_in_total", 1);
            values.put("is_active", 1);
            values.put("balance_cents", 0);
            values.put("sort_order", i + 1);
            values.put("created_at", System.currentTimeMillis());
            db.insertWithOnConflict("accounts", null, values, SQLiteDatabase.CONFLICT_IGNORE);
        }
    }

    private void seedDefaultCategories(SQLiteDatabase db) {
        String[] expense = new String[]{"三餐", "零食", "衣服", "交通", "旅行", "孩子", "宠物", "话费网费", "烟酒", "学习", "日用品", "住房", "美妆", "医疗", "发红包", "汽车/加油", "娱乐", "请客送礼", "电器数码", "运动", "其它", "水电煤"};
        String[] income = new String[]{"工资", "生活费", "收红包", "外快", "股票基金", "其它"};
        for (int i = 0; i < expense.length; i++) {
            insertCategory(db, expense[i], "expense", "", String.valueOf(expense[i].charAt(0)), i + 1);
        }
        for (int i = 0; i < income.length; i++) {
            insertCategory(db, income[i], "income", "", String.valueOf(income[i].charAt(0)), i + 1);
        }
    }

    private void insertCategory(SQLiteDatabase db, String name, String type, String parent, String icon, int order) {
        ContentValues values = new ContentValues();
        values.put("name", name);
        values.put("type", type);
        values.put("parent_name", parent);
        values.put("icon", icon);
        values.put("sort_order", order);
        values.put("is_active", 1);
        db.insertWithOnConflict("categories", null, values, SQLiteDatabase.CONFLICT_IGNORE);
    }

    private void seedDefaultInvestments(SQLiteDatabase db) {
        long count = 0;
        try (Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM investment_holdings", null)) {
            if (cursor.moveToFirst()) {
                count = cursor.getLong(0);
            }
        }
        if (count == 0) {
            insertInvestmentSeed(db, "fund", "008702", "华夏黄金ETF联接C",
                    566.0286, 2.443127, 0.0, 1.6873, 2.31, "2026-11-27");
            insertInvestmentSeed(db, "fund", "002207", "前海开源金银珠宝混合C",
                    522.9782, 3.614873, 0.0, 2.1590, 5.83, "2026-11-27");
            insertInvestmentSeed(db, "fund", "017141", "华宝中证有色金属ETF发起式联接C",
                    3183.3097, 2.014919, 0.0, 1.1995, 5.67, "2026-11-27");
            insertInvestmentSeed(db, "fund", "021528", "财通成长优选混合C",
                    25.0894, 5.922023, 0.0, 2.5170, 12.82, "2026-11-27");
            insertInvestmentSeed(db, "gold", "1961543816", "浙商黄金",
                    18.0, 942.76, 0.004, 779.18, 0.0, "2026-11-27");
        }
        syncInvestmentAccountBalances(db);
    }

    private void insertInvestmentSeed(SQLiteDatabase db, String assetType, String code, String name,
            double quantity, double avgCost, double feeRate, double lastPrice,
            double dailyChangePct, String priceDate) {
        ContentValues values = new ContentValues();
        values.put("asset_type", assetType);
        values.put("code", code);
        values.put("name", name);
        values.put("quantity", quantity);
        values.put("avg_cost", avgCost);
        values.put("fee_rate", feeRate);
        values.put("last_price", lastPrice);
        values.put("daily_change_pct", dailyChangePct);
        values.put("price_date", priceDate);
        values.put("updated_at", System.currentTimeMillis());
        db.insert("investment_holdings", null, values);
    }

    long insert(Transaction transaction) {
        if (transaction == null) {
            return -1;
        }
        SQLiteDatabase db = getWritableDatabase();
        normalizeTransaction(transaction);
        db.beginTransaction();
        try {
            long result = db.insertWithOnConflict("transactions", null, transactionValues(transaction), SQLiteDatabase.CONFLICT_IGNORE);
            if (result == -1) {
                return -1;
            }
            transaction.id = result;
            applyTransactionToAccount(db, transaction);
            db.setTransactionSuccessful();
            return result;
        } finally {
            db.endTransaction();
        }
    }

    boolean update(Transaction transaction) {
        if (transaction == null || transaction.id <= 0) {
            return false;
        }
        SQLiteDatabase db = getWritableDatabase();
        Transaction old = transactionById(transaction.id);
        if (old == null) {
            return false;
        }
        if (old.confirmStatus == Transaction.CONFIRM_IGNORED
                || transaction.confirmStatus == Transaction.CONFIRM_IGNORED) {
            return false;
        }
        normalizeTransaction(transaction);
        transaction.createdAt = old.createdAt;
        transaction.notificationKey = old.notificationKey;
        transaction.confirmStatus = old.confirmStatus;
        transaction.confirmTag = old.confirmTag;
        transaction.confirmedAt = old.confirmedAt;
        db.beginTransaction();
        try {
            applyTransactionToAccount(db, old, -1);
            int rows = db.update("transactions", transactionValues(transaction), "id=?",
                    new String[]{String.valueOf(transaction.id)});
            if (rows > 0) {
                applyTransactionToAccount(db, transaction, 1);
                if (!syncGoldTradeOnUpdate(db, old, transaction)) {
                    return false;
                }
            }
            db.setTransactionSuccessful();
            return rows > 0;
        } finally {
            db.endTransaction();
        }
    }

    Transaction transactionById(long id) {
        try (Cursor cursor = getReadableDatabase().query(
                "transactions", null, "id=?", new String[]{String.valueOf(id)},
                null, null, null, "1")) {
            if (cursor.moveToFirst()) {
                return fromCursor(cursor);
            }
        }
        return null;
    }

    Transaction delete(long id) {
        Transaction tx = transactionById(id);
        if (tx == null) return null;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (tx.confirmStatus != Transaction.CONFIRM_IGNORED) {
                applyTransactionToAccount(db, tx, -1);
                if (!reverseGoldTradeByTxId(db, id, tx)) {
                    return null;
                }
            }
            db.delete("transactions", "id=?", new String[]{String.valueOf(id)});
            db.setTransactionSuccessful();
            return tx;
        } finally {
            db.endTransaction();
        }
    }

    long reInsert(Transaction tx) {
        if (tx == null || tx.confirmStatus == Transaction.CONFIRM_IGNORED) {
            return -1;
        }
        normalizeTransaction(tx);
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long newId = db.insertWithOnConflict("transactions", null, transactionValues(tx), SQLiteDatabase.CONFLICT_IGNORE);
            if (newId != -1) {
                tx.id = newId;
                applyTransactionToAccount(db, tx, 1);
                if (tx.goldHoldingId > 0 && tx.goldGrams > 0
                        && ("buy".equals(tx.goldDirection) || "sell".equals(tx.goldDirection))) {
                    if (!restoreGoldTradeForReInsert(db, tx)) {
                        return -1;
                    }
                }
                db.setTransactionSuccessful();
            }
            return newId;
        } finally {
            db.endTransaction();
        }
    }

    void addAccount(String name, String accountType) {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.length() == 0 || "未确认账户".equals(cleanName)) {
            return;
        }
        ContentValues values = new ContentValues();
        values.put("name", cleanName);
        values.put("kind", "asset");
        values.put("account_type", accountType == null || accountType.trim().length() == 0 ? "asset" : accountType.trim());
        values.put("currency", "CNY");
        values.put("include_in_total", 1);
        values.put("is_active", 1);
        values.put("balance_cents", 0);
        values.put("sort_order", 90 + accounts().size());
        values.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("accounts", null, values, SQLiteDatabase.CONFLICT_IGNORE);
        ContentValues update = new ContentValues();
        update.put("account_type", values.getAsString("account_type"));
        update.put("include_in_total", 1);
        update.put("is_active", 1);
        getWritableDatabase().update("accounts", update, "name=?", new String[]{cleanName});
    }

    boolean hideAccount(String name) {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.length() == 0 || "未确认账户".equals(cleanName)) {
            return false;
        }
        ContentValues values = new ContentValues();
        values.put("is_active", 0);
        values.put("include_in_total", 0);
        return getWritableDatabase().update("accounts", values, "name=?", new String[]{cleanName}) > 0;
    }

    String inferAccount(String rawText, String sourceApp) {
        String account = ClassificationRules.inferAccount(rawText, sourceApp);
        if (!"未确认账户".equals(account)) {
            return account;
        }
        String text = ((rawText == null ? "" : rawText) + " " + (sourceApp == null ? "" : sourceApp)).toLowerCase(Locale.CHINA);
        for (Account candidate : accounts()) {
            String name = candidate.name == null ? "" : candidate.name.trim();
            if (name.length() > 0 && text.contains(name.toLowerCase(Locale.CHINA))) {
                return name;
            }
        }
        return account;
    }

    long setAccountBalance(String accountName, long newBalanceCents) {
        SQLiteDatabase db = getWritableDatabase();
        ensureAccount(db, accountName);
        long oldBalance = accountBalance(db, accountName);
        ContentValues values = new ContentValues();
        values.put("balance_cents", newBalanceCents);
        db.update("accounts", values, "name=?", new String[]{accountName});

        Transaction transaction = new Transaction();
        transaction.type = "adjustment";
        transaction.amountCents = Math.abs(newBalanceCents - oldBalance);
        transaction.sourceApp = "手动";
        transaction.accountName = accountName;
        transaction.category = "平账";
        transaction.merchant = accountName;
        transaction.note = "平账：" + formatMoneySigned(oldBalance) + " -> " + formatMoneySigned(newBalanceCents);
        transaction.notificationKey = "adjust:" + accountName + ":" + System.currentTimeMillis();
        transaction.occurredAt = System.currentTimeMillis();
        insert(transaction);
        return newBalanceCents - oldBalance;
    }

    long transfer(String fromAccount, String toAccount, long amountCents, String note) {
        if (fromAccount == null || toAccount == null
                || fromAccount.length() == 0 || toAccount.length() == 0
                || "未确认账户".equals(fromAccount) || "未确认账户".equals(toAccount)
                || fromAccount.equals(toAccount) || amountCents <= 0) {
            return -1;
        }
        Transaction transaction = new Transaction();
        transaction.type = "transfer";
        transaction.amountCents = amountCents;
        transaction.sourceApp = "手动";
        transaction.accountName = fromAccount;
        transaction.targetAccountName = toAccount;
        transaction.category = "转账";
        transaction.merchant = toAccount;
        transaction.note = note == null ? "" : note;
        transaction.notificationKey = "transfer:" + fromAccount + ":" + toAccount + ":" + System.currentTimeMillis();
        transaction.occurredAt = System.currentTimeMillis();
        return insert(transaction);
    }

    Transaction completeRecentBankTransferTo(String toAccount, ParsedPayment incomingPayment) {
        if (incomingPayment == null
                || toAccount == null
                || toAccount.length() == 0
                || "未确认账户".equals(toAccount)
                || incomingPayment.amountCents <= 0) {
            return null;
        }
        long occurredAt = incomingPayment.occurredAt > 0 ? incomingPayment.occurredAt : System.currentTimeMillis();
        long windowStart = occurredAt - 300000L;
        long windowEnd = occurredAt + 300000L;
        Transaction candidate = null;
        try (Cursor cursor = getReadableDatabase().query(
                "transactions", null,
                "type='expense' AND amount_cents=? AND account_name<>? AND occurred_at>=? AND occurred_at<=? AND confirm_status<>2",
                new String[]{
                        String.valueOf(incomingPayment.amountCents),
                        toAccount,
                        String.valueOf(windowStart),
                        String.valueOf(windowEnd)
                },
                null, null, "occurred_at DESC", "8")) {
            while (cursor.moveToNext()) {
                Transaction tx = fromCursor(cursor);
                if (!isKnownBankName(tx.accountName) && !isKnownBankName(tx.sourceApp)) {
                    continue;
                }
                String text = ((tx.rawText == null ? "" : tx.rawText) + " " + (tx.note == null ? "" : tx.note));
                if (looksLikeInternalTransferOut(text, toAccount)) {
                    candidate = tx;
                    break;
                }
            }
        }
        if (candidate == null) {
            return null;
        }
        candidate.type = "transfer";
        candidate.targetAccountName = toAccount;
        candidate.category = "转账";
        candidate.merchant = toAccount;
        candidate.note = appendText(candidate.note, incomingPayment.rawText);
        candidate.rawText = appendText(candidate.rawText, incomingPayment.rawText);
        candidate.updatedAt = System.currentTimeMillis();
        return update(candidate) ? candidate : null;
    }

    boolean hasNotificationKey(String notificationKey) {
        if (notificationKey == null || notificationKey.length() == 0) {
            return false;
        }
        try (Cursor cursor = getReadableDatabase().query(
                "transactions", new String[]{"id"}, "notification_key=?",
                new String[]{notificationKey}, null, null, null, "1")) {
            return cursor.moveToFirst();
        }
    }

    List<Transaction> recent(int limit) {
        ArrayList<Transaction> results = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "transactions", null, "confirm_status<>2", null, null, null,
                "occurred_at DESC", String.valueOf(limit))) {
            while (cursor.moveToNext()) {
                results.add(fromCursor(cursor));
            }
        }
        return results;
    }

    List<Transaction> between(long startMillis, long endMillis) {
        ArrayList<Transaction> results = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "transactions", null,
                "occurred_at >= ? AND occurred_at < ? AND confirm_status<>2",
                new String[]{String.valueOf(startMillis), String.valueOf(endMillis)},
                null, null, "occurred_at DESC")) {
            while (cursor.moveToNext()) {
                results.add(fromCursor(cursor));
            }
        }
        return results;
    }

    List<Transaction> search(String query, int limit) {
        String value = query == null ? "" : query.trim();
        if (value.length() == 0) {
            return recent(limit);
        }
        String like = "%" + value + "%";
        ArrayList<Transaction> results = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "transactions", null,
                "(category LIKE ? OR merchant LIKE ? OR note LIKE ? OR account_name LIKE ? OR target_account LIKE ? OR tags LIKE ? OR source_app LIKE ? OR CAST(amount_cents AS TEXT) LIKE ?) AND confirm_status<>2",
                new String[]{like, like, like, like, like, like, like, like},
                null, null, "occurred_at DESC", String.valueOf(limit))) {
            while (cursor.moveToNext()) {
                results.add(fromCursor(cursor));
            }
        }
        return results;
    }

    List<Account> accounts() {
        ArrayList<Account> results = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "accounts", null, "is_active=1", null, null, null, "sort_order ASC, id ASC")) {
            while (cursor.moveToNext()) {
                Account account = new Account();
                account.id = cursor.getLong(cursor.getColumnIndexOrThrow("id"));
                account.name = cursor.getString(cursor.getColumnIndexOrThrow("name"));
                account.kind = cursor.getString(cursor.getColumnIndexOrThrow("kind"));
                account.accountType = cursor.getString(cursor.getColumnIndexOrThrow("account_type"));
                account.currency = cursor.getString(cursor.getColumnIndexOrThrow("currency"));
                account.includeInTotal = cursor.getInt(cursor.getColumnIndexOrThrow("include_in_total")) == 1;
                account.active = cursor.getInt(cursor.getColumnIndexOrThrow("is_active")) == 1;
                account.balanceCents = cursor.getLong(cursor.getColumnIndexOrThrow("balance_cents"));
                account.creditLimitCents = cursor.getLong(cursor.getColumnIndexOrThrow("credit_limit_cents"));
                account.billDate = cursor.getInt(cursor.getColumnIndexOrThrow("bill_date"));
                account.dueDate = cursor.getInt(cursor.getColumnIndexOrThrow("due_date"));
                account.sortOrder = cursor.getInt(cursor.getColumnIndexOrThrow("sort_order"));
                results.add(account);
            }
        }
        return results;
    }

    List<String> accountNames() {
        ArrayList<String> names = new ArrayList<>();
        names.add("未确认账户");
        for (Account account : accounts()) {
            names.add(account.name);
        }
        return names;
    }

    List<Category> categories(String type) {
        ArrayList<Category> results = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "categories", null, "type=? AND is_active=1", new String[]{type},
                null, null, "sort_order ASC, id ASC")) {
            while (cursor.moveToNext()) {
                Category category = new Category();
                category.id = cursor.getLong(cursor.getColumnIndexOrThrow("id"));
                category.name = cursor.getString(cursor.getColumnIndexOrThrow("name"));
                category.type = cursor.getString(cursor.getColumnIndexOrThrow("type"));
                category.parentName = cursor.getString(cursor.getColumnIndexOrThrow("parent_name"));
                category.icon = cursor.getString(cursor.getColumnIndexOrThrow("icon"));
                category.sortOrder = cursor.getInt(cursor.getColumnIndexOrThrow("sort_order"));
                category.active = cursor.getInt(cursor.getColumnIndexOrThrow("is_active")) == 1;
                results.add(category);
            }
        }
        return results;
    }

    List<String> categoryNames(String type) {
        ArrayList<String> names = new ArrayList<>();
        for (Category category : categories(type)) {
            names.add(category.name);
        }
        return names;
    }

    void addCategory(String name, String type) {
        if (name == null || name.trim().length() == 0) {
            return;
        }
        insertCategory(getWritableDatabase(), name.trim(), type, "", name.trim().substring(0, 1), 99);
    }

    long totalByKind(String kind) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT COALESCE(SUM(balance_cents), 0) FROM accounts WHERE kind=? AND include_in_total=1 AND is_active=1",
                new String[]{kind})) {
            if (cursor.moveToFirst()) {
                return cursor.getLong(0);
            }
        }
        return 0;
    }

    long sumSince(String type, long sinceMillis) {
        return sumBetween(type, sinceMillis, Long.MAX_VALUE);
    }

    long sumBetween(String type, long startMillis, long endMillis) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT COALESCE(SUM(amount_cents), 0) FROM transactions WHERE type=? AND occurred_at>=? AND occurred_at<? AND confirm_status<>2",
                new String[]{type, String.valueOf(startMillis), String.valueOf(endMillis)})) {
            if (cursor.moveToFirst()) {
                return cursor.getLong(0);
            }
        }
        return 0;
    }

    long categoryExpenseBetween(String category, long startMillis, long endMillis) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT COALESCE(SUM(amount_cents), 0) FROM transactions WHERE type='expense' AND category=? AND occurred_at>=? AND occurred_at<? AND confirm_status<>2",
                new String[]{category, String.valueOf(startMillis), String.valueOf(endMillis)})) {
            if (cursor.moveToFirst()) {
                return cursor.getLong(0);
            }
        }
        return 0;
    }

    List<Budget> budgets() {
        ArrayList<Budget> results = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "budgets", null, null, null, null, null, "start_at DESC, category ASC")) {
            while (cursor.moveToNext()) {
                Budget budget = new Budget();
                budget.id = cursor.getLong(cursor.getColumnIndexOrThrow("id"));
                budget.period = cursor.getString(cursor.getColumnIndexOrThrow("period"));
                budget.category = cursor.getString(cursor.getColumnIndexOrThrow("category"));
                budget.amountCents = cursor.getLong(cursor.getColumnIndexOrThrow("amount_cents"));
                budget.startAt = cursor.getLong(cursor.getColumnIndexOrThrow("start_at"));
                budget.endAt = cursor.getLong(cursor.getColumnIndexOrThrow("end_at"));
                budget.alertThreshold = cursor.getInt(cursor.getColumnIndexOrThrow("alert_threshold"));
                results.add(budget);
            }
        }
        return results;
    }

    void saveMonthlyBudget(String category, long amountCents) {
        long[] range = currentMonthRange();
        ContentValues values = new ContentValues();
        values.put("period", "month");
        values.put("category", category == null || category.length() == 0 ? "总预算" : category);
        values.put("amount_cents", amountCents);
        values.put("start_at", range[0]);
        values.put("end_at", range[1]);
        values.put("alert_threshold", 80);
        getWritableDatabase().insertWithOnConflict("budgets", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    List<InvestmentHolding> allInvestments() {
        return queryInvestments(getReadableDatabase(), null);
    }

    List<InvestmentHolding> investmentsByType(String assetType) {
        return queryInvestments(getReadableDatabase(), normalizeInvestmentType(assetType));
    }

    InvestmentHolding investmentById(long id) {
        return investmentById(getReadableDatabase(), id);
    }

    long upsertInvestment(InvestmentHolding holding) {
        if (holding == null) {
            return -1;
        }
        SQLiteDatabase db = getWritableDatabase();
        ContentValues values = investmentValues(holding);
        db.beginTransaction();
        try {
            long id = holding.id;
            InvestmentHolding oldHolding = id > 0 ? investmentById(db, id) : null;
            if (id <= 0) {
                id = db.insert("investment_holdings", null, values);
                if (id == -1) {
                    return -1;
                }
                holding.id = id;
            } else {
                int rows = db.update("investment_holdings", values, "id=?",
                        new String[]{String.valueOf(id)});
                if (rows <= 0) {
                    return -1;
                }
            }
            if ("gold".equals(normalizeInvestmentType(holding.assetType))) {
                boolean qtyOrCostChanged = oldHolding == null
                        || Math.abs(oldHolding.quantity - holding.quantity) > 0.0001
                        || Math.abs(oldHolding.avgCost - holding.avgCost) > 0.0001;
                if (qtyOrCostChanged) {
                    db.delete("gold_lots", "holding_id=?", new String[]{String.valueOf(id)});
                    rebaseGoldHolding(db, id, holding.quantity, holding.avgCost);
                }
            }
            syncInvestmentAccountBalances(db);
            db.setTransactionSuccessful();
            return id;
        } finally {
            db.endTransaction();
        }
    }

    void deleteInvestment(long id) {
        if (id <= 0) {
            return;
        }
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("gold_lots", "holding_id=?", new String[]{String.valueOf(id)});
            db.delete("investment_holdings", "id=?", new String[]{String.valueOf(id)});
            syncInvestmentAccountBalances(db);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    void updateInvestmentQuote(long id, double lastPrice, double dailyChangePct, String priceDate, long updatedAt) {
        if (id <= 0) {
            return;
        }
        SQLiteDatabase db = getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put("last_price", lastPrice);
        values.put("daily_change_pct", dailyChangePct);
        values.put("price_date", priceDate == null ? "" : priceDate);
        values.put("updated_at", updatedAt);
        db.beginTransaction();
        try {
            db.update("investment_holdings", values, "id=?", new String[]{String.valueOf(id)});
            syncInvestmentAccountBalances(db);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    void recordGoldTrade(long id, boolean isBuy, double grams, double unitPrice) {
        recordGoldTrade(id, isBuy, grams, unitPrice, true, -1.0);
    }

    /**
     * 记录黄金买卖：
     * - 买入：从「浙商银行」扣款，流入「黄金交易池」并按加权法重算均价。
     * - 卖出/赎回：从「黄金交易池」扣减克重，实际到账金额（已扣赎回手续费）回款至「浙商银行」。
     */
    void recordGoldTrade(long id, boolean isBuy, double grams, double unitPrice,
                         boolean syncZheshangBank, double actualBankAmountYuan) {
        if (id <= 0 || grams <= 0) {
            return;
        }
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            InvestmentHolding holding = investmentById(db, id);
            if (holding == null) {
                return;
            }
            double newQuantity;
            double newAvgCost;
            long zheshangDeltaCents = 0L;
            if ("gold".equals(holding.assetType)) {
                boolean[] ok = new boolean[]{true};
                List<GoldLot> openLots = computeOpenGoldLots(db, id, ok);
                long now = System.currentTimeMillis();
                if (isBuy) {
                    openLots.add(new GoldLot(grams, unitPrice, now, "手动买入"));
                    zheshangDeltaCents = -Math.round(grams * unitPrice * 100.0);
                } else {
                    double soldGrams = Math.min(holding.quantity, grams);
                    deductGoldLotsLowestFirst(openLots, soldGrams);
                    if (actualBankAmountYuan > 0) {
                        zheshangDeltaCents = Math.round(actualBankAmountYuan * 100.0);
                    } else {
                        zheshangDeltaCents = Math.round(soldGrams * unitPrice * 100.0);
                    }
                }
                double[] summary = summarizeGoldLots(openLots);
                newQuantity = summary[0];
                newAvgCost = summary[1];
                replaceBaselineGoldLots(db, id, openLots);
                ContentValues values = new ContentValues();
                values.put("quantity", newQuantity);
                values.put("avg_cost", newAvgCost);
                values.put("updated_at", now);
                db.update("investment_holdings", values, "id=?", new String[]{String.valueOf(id)});
                rebaseGoldHolding(db, id, newQuantity, newAvgCost);
            } else {
                if (isBuy) {
                    newQuantity = holding.quantity + grams;
                    newAvgCost = newQuantity > 0
                            ? (holding.quantity * holding.avgCost + grams * unitPrice) / newQuantity
                            : 0;
                    zheshangDeltaCents = -Math.round(grams * unitPrice * 100.0);
                } else {
                    double soldGrams = Math.min(holding.quantity, grams);
                    newQuantity = Math.max(0, holding.quantity - soldGrams);
                    newAvgCost = newQuantity > 0 ? holding.avgCost : 0;
                    if (actualBankAmountYuan > 0) {
                        zheshangDeltaCents = Math.round(actualBankAmountYuan * 100.0);
                    } else {
                        zheshangDeltaCents = Math.round(soldGrams * unitPrice * 100.0);
                    }
                }
                ContentValues values = new ContentValues();
                values.put("quantity", newQuantity);
                values.put("avg_cost", newAvgCost);
                values.put("updated_at", System.currentTimeMillis());
                db.update("investment_holdings", values, "id=?", new String[]{String.valueOf(id)});
            }

            if (syncZheshangBank && zheshangDeltaCents != 0L) {
                ensureAssetAccountExists(db, ZHESHANG_BANK_ACCOUNT, 18);
                db.execSQL("UPDATE accounts SET balance_cents = balance_cents + ? WHERE name = ?",
                        new Object[]{zheshangDeltaCents, ZHESHANG_BANK_ACCOUNT});
            }
            syncInvestmentAccountBalances(db);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    GoldTradeResult applyGoldTradeTransaction(String bankAccount, boolean isBuy, long amountCents,
                                              double explicitGrams, String sourceApp, String rawText,
                                              String notificationKey, long occurredAt, String dedupeKey) {
        return applyGoldTradeTransaction(0L, bankAccount, isBuy, amountCents, explicitGrams,
                sourceApp, rawText, notificationKey, occurredAt, dedupeKey);
    }

    /**
     * 原子黄金交易入口（单事务提交：防重检查 -> 写转账账单 -> 更新银行余额 -> 写 gold_trades -> 按序重放持仓 -> 同步交易池市值）。
     * 全程严格不做 0.996 / 手续费二次扣减，直接按实际到账/实付金额统计。
     */
    GoldTradeResult applyGoldTradeTransaction(long targetHoldingId, String bankAccount, boolean isBuy, long amountCents,
                                              double explicitGrams, String sourceApp, String rawText,
                                              String notificationKey, long occurredAt, String dedupeKey) {
        if (amountCents <= 0) {
            return GoldTradeResult.error("金额无效");
        }
        String bank = (bankAccount == null || bankAccount.trim().length() == 0 || "未确认账户".equals(bankAccount))
                ? ZHESHANG_BANK_ACCOUNT : bankAccount.trim();
        String direction = isBuy ? "buy" : "sell";
        long eventTime = occurredAt > 0 ? occurredAt : System.currentTimeMillis();
        long now = System.currentTimeMillis();
        String cleanRaw = rawText == null ? "" : rawText.trim();
        String cleanSource = sourceApp == null ? "" : sourceApp.trim();
        String effectiveSource = cleanSource.length() > 0 ? cleanSource : bank;
        String cleanDedupe = (dedupeKey == null || dedupeKey.trim().length() == 0)
                ? ("gold:" + direction + ":" + amountCents + ":" + now + ":" + Math.abs(cleanRaw.hashCode()))
                : dedupeKey.trim();

        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            // 1. 幂等/跨源一对一防重检查（必须先于写入）
            long existingTxId = findDuplicateGoldTradeTxId(db, cleanDedupe, notificationKey, effectiveSource, direction, amountCents, eventTime);
            if (existingTxId > 0) {
                double existingGrams = goldTradeGramsByTxId(db, existingTxId);
                appendMatchedSource(db, existingTxId, effectiveSource);
                if (cleanDedupe.startsWith("order:")) {
                    bindOrderDedupeKeyIfAbsent(db, existingTxId, cleanDedupe);
                }
                enrichGoldTransactionNote(db, existingTxId, cleanRaw);
                db.setTransactionSuccessful();
                return GoldTradeResult.dup(existingTxId, existingGrams);
            }

            // 2. 选取黄金持仓（优先校验传入的目标持仓 ID，未传则选默认浙商黄金 SKU）
            InvestmentHolding gold;
            if (targetHoldingId > 0) {
                gold = investmentById(db, targetHoldingId);
                if (gold == null || !"gold".equals(gold.assetType)) {
                    return GoldTradeResult.error("目标黄金持仓不存在");
                }
            } else {
                gold = defaultGoldHolding(db);
                if (gold == null) {
                    return GoldTradeResult.error("未找到黄金持仓记录");
                }
            }

            // 3. 确保该持仓有成本/克重基线（在首次写入 gold_trades 前固化，供后续删除/编辑按序重放）
            ensureGoldBaseline(db, gold);

            // 4. 解析克重（优先显式克重，其次用可信行情/成本价校验整克推断）
            double amountYuan = amountCents / 100.0;
            double grams;
            if (explicitGrams > 0) {
                grams = explicitGrams;
            } else {
                double refPrice = gold.lastPrice > 0 ? gold.lastPrice : gold.avgCost;
                if (refPrice <= 0) {
                    return GoldTradeResult.error("暂无有效金价，无法自动推算克重");
                }
                double rawGrams = amountYuan / refPrice;
                long rounded = Math.round(rawGrams);
                if (rounded < 1 || Math.abs(rawGrams - rounded) > 0.35) {
                    return GoldTradeResult.error("金额与整克金价偏差过大，请手动确认");
                }
                grams = (double) rounded;
            }

            // 5. 卖出防超卖静默截断
            if (!isBuy && grams > gold.quantity + 0.0001) {
                return GoldTradeResult.error("当前黄金持仓不足 " + formatGrams(grams) + "，请先核对持仓");
            }

            // 6. 写入已确认内部转账账单（银行卡 <-> 黄金交易池），避免污染日常收支
            Transaction tx = new Transaction();
            tx.type = "transfer";
            tx.amountCents = amountCents;
            tx.sourceApp = effectiveSource;
            tx.accountName = isBuy ? bank : INVESTMENT_GOLD_ACCOUNT;
            tx.targetAccountName = isBuy ? INVESTMENT_GOLD_ACCOUNT : bank;
            tx.category = isBuy ? "买金" : "卖金";
            String gramLabel = formatGrams(grams);
            tx.confirmTag = (isBuy ? "买金 " : "卖金 ") + gramLabel;
            tx.tags = tx.confirmTag;
            tx.merchant = gold.name;
            tx.note = cleanRaw.length() > 0 ? cleanRaw : tx.confirmTag;
            tx.rawText = cleanRaw;
            tx.notificationKey = (notificationKey == null || notificationKey.trim().length() == 0)
                    ? ("gold:" + direction + ":" + amountCents + ":" + now)
                    : notificationKey.trim();
            tx.occurredAt = eventTime;
            tx.createdAt = now;
            tx.updatedAt = now;
            tx.confirmStatus = Transaction.CONFIRM_CONFIRMED;
            tx.confirmedAt = now;
            normalizeTransaction(tx);

            long txId = db.insertWithOnConflict("transactions", null, transactionValues(tx), SQLiteDatabase.CONFLICT_IGNORE);
            if (txId <= 0) {
                long dupGoldTxId = goldTxIdByNotificationKey(db, tx.notificationKey);
                if (dupGoldTxId > 0) {
                    db.setTransactionSuccessful();
                    return GoldTradeResult.dup(dupGoldTxId, goldTradeGramsByTxId(db, dupGoldTxId));
                }
                return GoldTradeResult.error("存在同通知键的非黄金账单，请手动核对持仓");
            }

            // 7. 仅更新现金腿（银行卡余额），交易池余额随后统一按 克重 × 实时金价 重算
            ensureAssetAccountExists(db, bank, ZHESHANG_BANK_ACCOUNT.equals(bank) ? 18 : 25);
            long bankDelta = isBuy ? -amountCents : amountCents;
            db.execSQL("UPDATE accounts SET balance_cents = balance_cents + ? WHERE name = ?",
                    new Object[]{bankDelta, bank});

            // 8. 持久化 gold_trades 事件（含交易前均价基线 prev_avg_cost 与一对一来源列表 matched_sources）
            ContentValues gt = new ContentValues();
            gt.put("tx_id", txId);
            gt.put("holding_id", gold.id);
            gt.put("direction", direction);
            gt.put("grams", grams);
            gt.put("unit_price_cents", Math.round(amountCents / grams));
            gt.put("amount_cents", amountCents);
            gt.put("prev_avg_cost", gold.avgCost);
            gt.put("occurred_at", eventTime);
            gt.put("dedupe_key", cleanDedupe);
            gt.put("source_app", effectiveSource);
            gt.put("matched_sources", "|" + effectiveSource + "|");
            gt.put("created_at", now);
            db.insertWithOnConflict("gold_trades", null, gt, SQLiteDatabase.CONFLICT_IGNORE);

            // 9. 按基线与事件顺序重放持仓并同步黄金交易池余额 = 克重 × 实时金价
            if (!replayGoldHolding(db, gold.id)) {
                return GoldTradeResult.error("持仓克重不足，已回滚本次交易");
            }
            db.setTransactionSuccessful();
            return GoldTradeResult.ok(txId, grams);
        } finally {
            db.endTransaction();
        }
    }

    private InvestmentHolding defaultGoldHolding(SQLiteDatabase db) {
        try (Cursor cursor = db.query("investment_holdings", null, "asset_type='gold' AND code=?",
                new String[]{DEFAULT_GOLD_SKU}, null, null, "id ASC", "1")) {
            if (cursor.moveToFirst()) {
                return investmentFromCursor(cursor);
            }
        }
        List<InvestmentHolding> golds = queryInvestments(db, "gold");
        return golds.isEmpty() ? null : golds.get(0);
    }

    private long findDuplicateGoldTradeTxId(SQLiteDatabase db, String dedupeKey, String notificationKey,
                                            String sourceApp, String direction, long amountCents, long occurredAt) {
        boolean hasExplicitOrder = dedupeKey != null && dedupeKey.startsWith("order:");
        if (hasExplicitOrder) {
            try (Cursor c = db.query("gold_trades", new String[]{"tx_id"}, "dedupe_key=?",
                    new String[]{dedupeKey}, null, null, null, "1")) {
                if (c.moveToFirst()) return c.getLong(0);
            }
        }
        if (notificationKey != null && notificationKey.length() > 0) {
            long byGoldKey = goldTxIdByNotificationKey(db, notificationKey);
            if (byGoldKey > 0) return byGoldKey;
        }
        // 跨来源一对一防重（京东金融 <-> 浙商银行 / 手动买卖金 <-> 通知）：
        // 1) 不同明确订单号绝不合并（若新事件有 order: 则只匹配无 order: 的候选）
        // 2) 通过 matched_sources 做一对一来源占用，防止 京东A -> 银行A -> 银行B 吞掉 B
        long windowStart = occurredAt - 600000L;
        long windowEnd = occurredAt + 600000L;
        String src = sourceApp == null ? "" : sourceApp;
        String srcToken = "%|" + src + "|%";
        String sql = hasExplicitOrder
                ? "direction=? AND amount_cents=? AND source_app<>? AND matched_sources NOT LIKE ? AND dedupe_key NOT LIKE 'order:%' AND occurred_at>=? AND occurred_at<=?"
                : "direction=? AND amount_cents=? AND source_app<>? AND matched_sources NOT LIKE ? AND occurred_at>=? AND occurred_at<=?";
        try (Cursor c = db.query("gold_trades", new String[]{"tx_id"}, sql,
                new String[]{direction, String.valueOf(amountCents), src, srcToken,
                        String.valueOf(windowStart), String.valueOf(windowEnd)},
                null, null, "occurred_at DESC", "1")) {
            if (c.moveToFirst()) return c.getLong(0);
        }
        return 0L;
    }

    private long goldTxIdByNotificationKey(SQLiteDatabase db, String notificationKey) {
        if (notificationKey == null || notificationKey.length() == 0) return 0L;
        try (Cursor c = db.rawQuery(
                "SELECT gt.tx_id FROM gold_trades gt INNER JOIN transactions t ON t.id = gt.tx_id WHERE t.notification_key=? LIMIT 1",
                new String[]{notificationKey})) {
            if (c.moveToFirst()) return c.getLong(0);
        }
        return 0L;
    }

    private void appendMatchedSource(SQLiteDatabase db, long txId, String sourceApp) {
        if (txId <= 0 || sourceApp == null || sourceApp.length() == 0) return;
        String current = "";
        try (Cursor c = db.query("gold_trades", new String[]{"matched_sources"}, "tx_id=?",
                new String[]{String.valueOf(txId)}, null, null, null, "1")) {
            if (c.moveToFirst()) {
                current = c.getString(0);
                if (current == null) current = "";
            }
        }
        String token = "|" + sourceApp + "|";
        if (current.contains(token)) return;
        String updated = current.length() == 0 ? token : (current + sourceApp + "|");
        ContentValues v = new ContentValues();
        v.put("matched_sources", updated);
        db.update("gold_trades", v, "tx_id=?", new String[]{String.valueOf(txId)});
    }

    private long maxGoldTradeId(SQLiteDatabase db, long holdingId) {
        if (holdingId <= 0) return 0L;
        try (Cursor c = db.rawQuery("SELECT COALESCE(MAX(id), 0) FROM gold_trades WHERE holding_id=?",
                new String[]{String.valueOf(holdingId)})) {
            if (c.moveToFirst()) return c.getLong(0);
        }
        return 0L;
    }

    private long holdingBaseTradeId(SQLiteDatabase db, long holdingId) {
        if (holdingId <= 0) return 0L;
        try (Cursor c = db.query("investment_holdings", new String[]{"base_trade_id"}, "id=?",
                new String[]{String.valueOf(holdingId)}, null, null, null, "1")) {
            if (c.moveToFirst()) return c.getLong(0);
        }
        return 0L;
    }

    private void rebaseGoldHolding(SQLiteDatabase db, long holdingId, double quantity, double avgCost) {
        if (holdingId <= 0) return;
        ContentValues v = new ContentValues();
        v.put("base_quantity", Math.max(0.0, quantity));
        v.put("base_avg_cost", Math.max(0.0, avgCost));
        v.put("base_trade_id", maxGoldTradeId(db, holdingId));
        db.update("investment_holdings", v, "id=?", new String[]{String.valueOf(holdingId)});
    }

    private void ensureGoldBaseline(SQLiteDatabase db, InvestmentHolding gold) {
        if (gold == null || gold.id <= 0) return;
        double baseQty = -1;
        try (Cursor c = db.query("investment_holdings", new String[]{"base_quantity"}, "id=?",
                new String[]{String.valueOf(gold.id)}, null, null, null, "1")) {
            if (c.moveToFirst()) baseQty = c.getDouble(0);
        }
        if (baseQty < 0) {
            rebaseGoldHolding(db, gold.id, gold.quantity, gold.avgCost);
        }
    }

    List<GoldLot> openGoldLots(long holdingId) {
        if (holdingId <= 0) return new ArrayList<>();
        boolean[] ok = new boolean[]{true};
        return computeOpenGoldLots(getReadableDatabase(), holdingId, ok);
    }

    void saveGoldLots(long holdingId, List<GoldLot> lots) {
        if (holdingId <= 0) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            List<GoldLot> cleaned = new ArrayList<>();
            if (lots != null) {
                for (GoldLot lot : lots) {
                    if (lot != null && lot.grams > 0.000001 && lot.unitPrice >= 0) {
                        cleaned.add(new GoldLot(lot.grams, lot.unitPrice, lot.boughtAt, lot.note));
                    }
                }
            }
            replaceBaselineGoldLots(db, holdingId, cleaned);
            double[] summary = summarizeGoldLots(cleaned);
            ContentValues hv = new ContentValues();
            hv.put("quantity", summary[0]);
            hv.put("avg_cost", summary[1]);
            hv.put("updated_at", System.currentTimeMillis());
            db.update("investment_holdings", hv, "id=?", new String[]{String.valueOf(holdingId)});
            rebaseGoldHolding(db, holdingId, summary[0], summary[1]);
            syncInvestmentAccountBalances(db);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private void replaceBaselineGoldLots(SQLiteDatabase db, long holdingId, List<GoldLot> lots) {
        db.delete("gold_lots", "holding_id=?", new String[]{String.valueOf(holdingId)});
        long now = System.currentTimeMillis();
        if (lots == null) return;
        for (GoldLot lot : lots) {
            if (lot == null || lot.grams <= 0.000001) continue;
            ContentValues v = new ContentValues();
            v.put("holding_id", holdingId);
            v.put("grams", lot.grams);
            v.put("unit_price", Math.max(0.0, lot.unitPrice));
            v.put("bought_at", lot.boughtAt > 0 ? lot.boughtAt : now);
            v.put("note", lot.note == null ? "" : lot.note);
            v.put("created_at", now);
            db.insert("gold_lots", null, v);
        }
    }

    private static double[] summarizeGoldLots(List<GoldLot> lots) {
        double qty = 0.0;
        double totalCost = 0.0;
        if (lots != null) {
            for (GoldLot lot : lots) {
                if (lot != null && lot.grams > 0.000001) {
                    qty += lot.grams;
                    totalCost += lot.grams * lot.unitPrice;
                }
            }
        }
        if (qty <= 0.000001) {
            return new double[]{0.0, 0.0};
        }
        return new double[]{qty, totalCost / qty};
    }

    private static boolean deductGoldLotsLowestFirst(List<GoldLot> openLots, double gramsToSell) {
        if (gramsToSell <= 0.000001) return true;
        Collections.sort(openLots, new Comparator<GoldLot>() {
            @Override
            public int compare(GoldLot a, GoldLot b) {
                int c = Double.compare(a.unitPrice, b.unitPrice);
                if (c != 0) return c;
                c = Long.compare(a.boughtAt, b.boughtAt);
                if (c != 0) return c;
                return Long.compare(a.id, b.id);
            }
        });
        double remaining = gramsToSell;
        for (GoldLot lot : openLots) {
            if (remaining <= 0.000001) break;
            if (lot.grams <= 0.000001) continue;
            if (lot.grams > remaining + 0.000001) {
                lot.grams -= remaining;
                remaining = 0.0;
            } else {
                remaining -= lot.grams;
                lot.grams = 0.0;
            }
        }
        for (int i = openLots.size() - 1; i >= 0; i--) {
            if (openLots.get(i).grams <= 0.000001) {
                openLots.remove(i);
            }
        }
        return remaining <= 0.0001;
    }

    private List<GoldLot> computeOpenGoldLots(SQLiteDatabase db, long holdingId, boolean[] okOut) {
        ArrayList<GoldLot> openLots = new ArrayList<>();
        if (okOut != null && okOut.length > 0) okOut[0] = true;
        if (holdingId <= 0) return openLots;

        double baseQty = -1;
        double baseAvg = 0;
        long baseTradeId = 0;
        double curQty = 0;
        double curAvg = 0;
        try (Cursor c = db.query("investment_holdings",
                new String[]{"base_quantity", "base_avg_cost", "base_trade_id", "quantity", "avg_cost"},
                "id=?", new String[]{String.valueOf(holdingId)}, null, null, null, "1")) {
            if (!c.moveToFirst()) {
                if (okOut != null && okOut.length > 0) okOut[0] = false;
                return openLots;
            }
            baseQty = c.getDouble(0);
            baseAvg = c.getDouble(1);
            baseTradeId = c.getLong(2);
            curQty = c.getDouble(3);
            curAvg = c.getDouble(4);
        }

        try (Cursor c = db.query("gold_lots",
                new String[]{"id", "grams", "unit_price", "bought_at", "note"},
                "holding_id=?", new String[]{String.valueOf(holdingId)},
                null, null, "bought_at ASC, id ASC")) {
            while (c.moveToNext()) {
                double g = c.getDouble(1);
                if (g <= 0.000001) continue;
                GoldLot lot = new GoldLot(g, Math.max(0.0, c.getDouble(2)), c.getLong(3), c.getString(4));
                lot.id = c.getLong(0);
                lot.holdingId = holdingId;
                openLots.add(lot);
            }
        }

        if (openLots.isEmpty()) {
            double fallbackQty = baseQty >= 0 ? baseQty : curQty;
            double fallbackAvg = baseQty >= 0 ? Math.max(0.0, baseAvg) : Math.max(0.0, curAvg);
            if (fallbackQty > 0.000001) {
                GoldLot synthetic = new GoldLot(fallbackQty, fallbackAvg, 0L, "持仓基线");
                synthetic.holdingId = holdingId;
                openLots.add(synthetic);
            }
        }

        try (Cursor c = db.query("gold_trades",
                new String[]{"id", "direction", "grams", "amount_cents", "occurred_at"},
                "holding_id=? AND id>?", new String[]{String.valueOf(holdingId), String.valueOf(baseTradeId)},
                null, null, "occurred_at ASC, id ASC")) {
            while (c.moveToNext()) {
                long gtId = c.getLong(0);
                String dir = c.getString(1);
                double grams = c.getDouble(2);
                double yuan = c.getLong(3) / 100.0;
                long occurredAt = c.getLong(4);
                if (grams <= 0.000001) continue;
                if ("buy".equals(dir)) {
                    GoldLot lot = new GoldLot(grams, yuan / grams, occurredAt, "买入");
                    lot.id = 1000000L + gtId;
                    lot.holdingId = holdingId;
                    openLots.add(lot);
                } else {
                    if (!deductGoldLotsLowestFirst(openLots, grams)) {
                        if (okOut != null && okOut.length > 0) okOut[0] = false;
                        return new ArrayList<>();
                    }
                }
            }
        }

        Collections.sort(openLots, new Comparator<GoldLot>() {
            @Override
            public int compare(GoldLot a, GoldLot b) {
                int c = Double.compare(a.unitPrice, b.unitPrice);
                if (c != 0) return c;
                return Long.compare(a.boughtAt, b.boughtAt);
            }
        });
        return openLots;
    }

    private boolean replayGoldHolding(SQLiteDatabase db, long holdingId) {
        if (holdingId <= 0) return true;
        boolean[] ok = new boolean[]{true};
        List<GoldLot> openLots = computeOpenGoldLots(db, holdingId, ok);
        if (!ok[0]) {
            return false;
        }
        double[] summary = summarizeGoldLots(openLots);
        ContentValues hv = new ContentValues();
        hv.put("quantity", summary[0]);
        hv.put("avg_cost", summary[1]);
        hv.put("updated_at", System.currentTimeMillis());
        db.update("investment_holdings", hv, "id=?", new String[]{String.valueOf(holdingId)});
        syncInvestmentAccountBalances(db);
        return true;
    }

    private long txIdByNotificationKey(SQLiteDatabase db, String notificationKey) {
        if (notificationKey == null || notificationKey.length() == 0) return 0L;
        try (Cursor c = db.query("transactions", new String[]{"id"}, "notification_key=?",
                new String[]{notificationKey}, null, null, null, "1")) {
            if (c.moveToFirst()) return c.getLong(0);
        }
        return 0L;
    }

    private double goldTradeGramsByTxId(SQLiteDatabase db, long txId) {
        try (Cursor c = db.query("gold_trades", new String[]{"grams"}, "tx_id=?",
                new String[]{String.valueOf(txId)}, null, null, null, "1")) {
            if (c.moveToFirst()) return c.getDouble(0);
        }
        return 0.0;
    }

    private void enrichGoldTransactionNote(SQLiteDatabase db, long txId, String extraRaw) {
        if (txId <= 0 || extraRaw == null || extraRaw.length() == 0) return;
        Transaction existing = transactionById(db, txId);
        if (existing == null) return;
        String mergedRaw = appendText(existing.rawText, extraRaw);
        String mergedNote = appendText(existing.note, extraRaw);
        if (mergedRaw.equals(existing.rawText) && mergedNote.equals(existing.note)) return;
        ContentValues v = new ContentValues();
        v.put("raw_text", mergedRaw);
        v.put("note", mergedNote);
        v.put("updated_at", System.currentTimeMillis());
        db.update("transactions", v, "id=?", new String[]{String.valueOf(txId)});
    }

    private void bindOrderDedupeKeyIfAbsent(SQLiteDatabase db, long txId, String orderDedupeKey) {
        if (txId <= 0 || orderDedupeKey == null || !orderDedupeKey.startsWith("order:")) return;
        ContentValues v = new ContentValues();
        v.put("dedupe_key", orderDedupeKey);
        db.update("gold_trades", v, "tx_id=? AND dedupe_key NOT LIKE 'order:%'",
                new String[]{String.valueOf(txId)});
    }

    private boolean reverseGoldTradeByTxId(SQLiteDatabase db, long txId, Transaction snapshotTarget) {
        if (txId <= 0) return true;
        long gtId = 0;
        long holdingId = 0;
        String direction = "";
        double grams = 0;
        double prevAvgCost = 0;
        String dedupeKey = "";
        try (Cursor c = db.query("gold_trades",
                new String[]{"id", "holding_id", "direction", "grams", "prev_avg_cost", "dedupe_key"},
                "tx_id=?", new String[]{String.valueOf(txId)}, null, null, null, "1")) {
            if (!c.moveToFirst()) return true;
            gtId = c.getLong(0);
            holdingId = c.getLong(1);
            direction = c.getString(2);
            grams = c.getDouble(3);
            prevAvgCost = c.getDouble(4);
            dedupeKey = c.getString(5);
        }
        long baseTradeId = holdingBaseTradeId(db, holdingId);
        if (snapshotTarget != null && gtId > baseTradeId) {
            snapshotTarget.goldHoldingId = holdingId;
            snapshotTarget.goldDirection = direction;
            snapshotTarget.goldGrams = grams;
            snapshotTarget.goldPrevAvgCost = prevAvgCost;
            snapshotTarget.goldDedupeKey = dedupeKey == null ? "" : dedupeKey;
        }
        db.delete("gold_trades", "tx_id=?", new String[]{String.valueOf(txId)});
        return replayGoldHolding(db, holdingId);
    }

    private boolean restoreGoldTradeForReInsert(SQLiteDatabase db, Transaction tx) {
        InvestmentHolding holding = investmentById(db, tx.goldHoldingId);
        if (holding == null) return false;
        long now = System.currentTimeMillis();
        String src = tx.sourceApp == null ? "" : tx.sourceApp;
        ContentValues gt = new ContentValues();
        gt.put("tx_id", tx.id);
        gt.put("holding_id", holding.id);
        gt.put("direction", tx.goldDirection);
        gt.put("grams", tx.goldGrams);
        gt.put("unit_price_cents", Math.round(tx.amountCents / tx.goldGrams));
        gt.put("amount_cents", tx.amountCents);
        gt.put("prev_avg_cost", tx.goldPrevAvgCost);
        gt.put("occurred_at", tx.occurredAt > 0 ? tx.occurredAt : now);
        String dKey = (tx.goldDedupeKey != null && tx.goldDedupeKey.length() > 0)
                ? tx.goldDedupeKey : ("gold:undo:" + tx.id + ":" + now);
        gt.put("dedupe_key", dKey);
        gt.put("source_app", src);
        gt.put("matched_sources", "|" + src + "|");
        gt.put("created_at", now);
        db.insertWithOnConflict("gold_trades", null, gt, SQLiteDatabase.CONFLICT_REPLACE);
        return replayGoldHolding(db, holding.id);
    }

    private boolean syncGoldTradeOnUpdate(SQLiteDatabase db, Transaction oldTx, Transaction newTx) {
        if (oldTx == null || newTx == null || newTx.id <= 0) return true;
        long holdingId = 0;
        double oldGrams = 0;
        long oldAmountCents = 0;
        try (Cursor c = db.query("gold_trades",
                new String[]{"holding_id", "grams", "amount_cents"},
                "tx_id=?", new String[]{String.valueOf(newTx.id)}, null, null, null, "1")) {
            if (!c.moveToFirst()) return true;
            holdingId = c.getLong(0);
            oldGrams = c.getDouble(1);
            oldAmountCents = c.getLong(2);
        }
        if (oldAmountCents == newTx.amountCents) {
            syncInvestmentAccountBalances(db);
            return true;
        }
        InvestmentHolding holding = investmentById(db, holdingId);
        double newGrams = oldGrams;
        if (holding != null && oldGrams > 0) {
            double refPrice = holding.lastPrice > 0 ? holding.lastPrice : holding.avgCost;
            double newYuan = newTx.amountCents / 100.0;
            if (refPrice > 0) {
                double inferred = newYuan / refPrice;
                long rounded = Math.round(inferred);
                if (rounded >= 1 && Math.abs(inferred - rounded) <= 0.35) {
                    newGrams = (double) rounded;
                }
            }
        }
        ContentValues gt = new ContentValues();
        gt.put("grams", newGrams);
        gt.put("amount_cents", newTx.amountCents);
        gt.put("unit_price_cents", newGrams > 0 ? Math.round(newTx.amountCents / newGrams) : 0L);
        db.update("gold_trades", gt, "tx_id=?", new String[]{String.valueOf(newTx.id)});
        return replayGoldHolding(db, holdingId);
    }

    static String formatGrams(double grams) {
        return (grams == Math.rint(grams))
                ? String.format(Locale.CHINA, "%.0fg", grams)
                : String.format(Locale.CHINA, "%.2fg", grams);
    }

    void syncInvestmentAccountBalances() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            syncInvestmentAccountBalances(db);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    long totalInvestmentValueCents(String assetType) {
        long total = 0;
        for (InvestmentHolding holding : queryInvestments(getReadableDatabase(), normalizeInvestmentType(assetType))) {
            total += holding.grossValueCents();
        }
        return total;
    }

    long totalInvestmentProfitCents(String assetType) {
        long total = 0;
        for (InvestmentHolding holding : queryInvestments(getReadableDatabase(), normalizeInvestmentType(assetType))) {
            total += holding.profitCents();
        }
        return total;
    }

    private List<InvestmentHolding> queryInvestments(SQLiteDatabase db, String assetType) {
        ArrayList<InvestmentHolding> results = new ArrayList<>();
        String selection = assetType == null ? null : "asset_type=?";
        String[] args = assetType == null ? null : new String[]{assetType};
        try (Cursor cursor = db.query("investment_holdings", null, selection, args,
                null, null, "asset_type ASC, id ASC")) {
            while (cursor.moveToNext()) {
                results.add(investmentFromCursor(cursor));
            }
        }
        return results;
    }

    private InvestmentHolding investmentById(SQLiteDatabase db, long id) {
        if (id <= 0) {
            return null;
        }
        try (Cursor cursor = db.query("investment_holdings", null, "id=?",
                new String[]{String.valueOf(id)}, null, null, null, "1")) {
            if (cursor.moveToFirst()) {
                return investmentFromCursor(cursor);
            }
        }
        return null;
    }

    private ContentValues investmentValues(InvestmentHolding holding) {
        if (holding.updatedAt <= 0) {
            holding.updatedAt = System.currentTimeMillis();
        }
        ContentValues values = new ContentValues();
        values.put("asset_type", holding.assetType == null ? "" : holding.assetType.trim());
        values.put("code", holding.code == null ? "" : holding.code.trim());
        values.put("name", holding.name == null ? "" : holding.name.trim());
        values.put("quantity", holding.quantity);
        values.put("avg_cost", holding.avgCost);
        values.put("fee_rate", holding.feeRate);
        values.put("last_price", holding.lastPrice);
        values.put("daily_change_pct", holding.dailyChangePct);
        values.put("price_date", holding.priceDate == null ? "" : holding.priceDate);
        values.put("updated_at", holding.updatedAt);
        return values;
    }

    private InvestmentHolding investmentFromCursor(Cursor cursor) {
        InvestmentHolding holding = new InvestmentHolding();
        holding.id = cursor.getLong(cursor.getColumnIndexOrThrow("id"));
        holding.assetType = cursor.getString(cursor.getColumnIndexOrThrow("asset_type"));
        holding.code = cursor.getString(cursor.getColumnIndexOrThrow("code"));
        holding.name = cursor.getString(cursor.getColumnIndexOrThrow("name"));
        holding.quantity = cursor.getDouble(cursor.getColumnIndexOrThrow("quantity"));
        holding.avgCost = cursor.getDouble(cursor.getColumnIndexOrThrow("avg_cost"));
        holding.feeRate = cursor.getDouble(cursor.getColumnIndexOrThrow("fee_rate"));
        holding.lastPrice = cursor.getDouble(cursor.getColumnIndexOrThrow("last_price"));
        holding.dailyChangePct = cursor.getDouble(cursor.getColumnIndexOrThrow("daily_change_pct"));
        holding.priceDate = cursor.getString(cursor.getColumnIndexOrThrow("price_date"));
        holding.updatedAt = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at"));
        return holding;
    }

    private void syncInvestmentAccountBalances(SQLiteDatabase db) {
        // 清理旧版「京东黄金」账户名，统一改为「黄金交易池」，避免总资产重复计算
        db.delete("accounts", "name=?", new String[]{LEGACY_GOLD_ACCOUNT});
        ensureAssetAccountExists(db, ZHESHANG_BANK_ACCOUNT, 18);
        syncInvestmentAccount(db, INVESTMENT_FUND_ACCOUNT, sumPoolValueCents(db, "fund"), 90);
        syncInvestmentAccount(db, INVESTMENT_GOLD_ACCOUNT, sumPoolValueCents(db, "gold"), 91);
    }

    private long sumPoolValueCents(SQLiteDatabase db, String assetType) {
        long total = 0;
        try (Cursor cursor = db.rawQuery(
                "SELECT quantity, last_price FROM investment_holdings WHERE asset_type=?",
                new String[]{assetType})) {
            while (cursor.moveToNext()) {
                total += Math.round(cursor.getDouble(0) * cursor.getDouble(1) * 100.0);
            }
        }
        return total;
    }

    private void ensureAssetAccountExists(SQLiteDatabase db, String accountName, int sortOrder) {
        ContentValues insert = new ContentValues();
        insert.put("name", accountName);
        insert.put("kind", "asset");
        insert.put("account_type", "asset");
        insert.put("currency", "CNY");
        insert.put("include_in_total", 1);
        insert.put("is_active", 1);
        insert.put("balance_cents", 0L);
        insert.put("sort_order", sortOrder);
        insert.put("created_at", System.currentTimeMillis());
        db.insertWithOnConflict("accounts", null, insert, SQLiteDatabase.CONFLICT_IGNORE);
    }

    private void syncInvestmentAccount(SQLiteDatabase db, String accountName, long balanceCents, int sortOrder) {
        ContentValues insert = new ContentValues();
        insert.put("name", accountName);
        insert.put("kind", "asset");
        insert.put("account_type", "investment");
        insert.put("currency", "CNY");
        insert.put("include_in_total", 1);
        insert.put("is_active", 1);
        insert.put("balance_cents", balanceCents);
        insert.put("sort_order", sortOrder);
        insert.put("created_at", System.currentTimeMillis());
        db.insertWithOnConflict("accounts", null, insert, SQLiteDatabase.CONFLICT_IGNORE);

        ContentValues update = new ContentValues();
        update.put("account_type", "investment");
        update.put("include_in_total", 1);
        update.put("is_active", 1);
        update.put("balance_cents", balanceCents);
        db.update("accounts", update, "name=?", new String[]{accountName});
    }

    private static String normalizeInvestmentType(String assetType) {
        if (assetType == null) {
            return null;
        }
        String value = assetType.trim();
        return value.length() == 0 ? null : value;
    }

    long insertPending(Transaction tx) {
        if (tx == null) {
            return -1;
        }
        tx.confirmStatus = Transaction.CONFIRM_PENDING;
        tx.confirmTag = "";
        tx.confirmedAt = 0L;
        return insert(tx);
    }

    List<Transaction> pendingTransactions(int limit) {
        ArrayList<Transaction> results = new ArrayList<>();
        int safeLimit = limit <= 0 ? 50 : limit;
        try (Cursor cursor = getReadableDatabase().query(
                "transactions", null, "confirm_status=0", null, null, null,
                "occurred_at DESC", String.valueOf(safeLimit))) {
            while (cursor.moveToNext()) {
                results.add(fromCursor(cursor));
            }
        }
        return results;
    }

    int pendingCount() {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM transactions WHERE confirm_status=0", null)) {
            if (cursor.moveToFirst()) {
                return cursor.getInt(0);
            }
        }
        return 0;
    }

    boolean confirmTransaction(long id, String category, String purposeTag, String note, boolean learnHabit) {
        if (id <= 0) {
            return false;
        }
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Transaction old = transactionById(db, id);
            if (old == null || old.confirmStatus == Transaction.CONFIRM_IGNORED) {
                return false;
            }
            long now = System.currentTimeMillis();
            String cleanCategory = category == null || category.trim().length() == 0
                    ? (old.category == null ? "" : old.category)
                    : category.trim();
            String cleanTag = purposeTag == null ? "" : purposeTag.trim();
            ContentValues values = new ContentValues();
            values.put("category", cleanCategory);
            values.put("confirm_tag", cleanTag);
            if (cleanTag.length() > 0) {
                values.put("tags", cleanTag);
            }
            if (note != null) {
                values.put("note", note);
            }
            values.put("confirm_status", Transaction.CONFIRM_CONFIRMED);
            values.put("confirmed_at", now);
            values.put("updated_at", now);
            int rows = db.update("transactions", values, "id=? AND confirm_status<>2",
                    new String[]{String.valueOf(id)});
            if (rows <= 0) {
                return false;
            }
            if (learnHabit && old.confirmStatus == Transaction.CONFIRM_PENDING) {
                String merchantKey = normalizeMerchantKey(old.merchant, old.sourceApp);
                int timeSlot = computeTimeSlot(old.occurredAt > 0 ? old.occurredAt : now);
                int amountBucket = computeAmountBucket(old.amountCents);
                recordHabitOn(db, merchantKey, timeSlot, amountBucket, cleanCategory, cleanTag, now);
                if (merchantKey.length() > 0) {
                    recordHabitOn(db, "", timeSlot, amountBucket, cleanCategory, cleanTag, now);
                }
            }
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    boolean ignorePendingTransaction(long id) {
        if (id <= 0) {
            return false;
        }
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Transaction old = transactionById(db, id);
            if (old == null) {
                return false;
            }
            if (old.confirmStatus == Transaction.CONFIRM_IGNORED) {
                db.setTransactionSuccessful();
                return true;
            }
            if (old.confirmStatus != Transaction.CONFIRM_PENDING) {
                return false;
            }
            long now = System.currentTimeMillis();
            ContentValues values = new ContentValues();
            values.put("confirm_status", Transaction.CONFIRM_IGNORED);
            values.put("confirmed_at", now);
            values.put("updated_at", now);
            int rows = db.update("transactions", values, "id=? AND confirm_status=0",
                    new String[]{String.valueOf(id)});
            if (rows != 1) {
                return false;
            }
            applyTransactionToAccount(db, old, -1);
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    long enrichRecentTransaction(Transaction incoming, long windowMs) {
        if (incoming == null
                || incoming.accountName == null
                || incoming.accountName.length() == 0
                || incoming.amountCents <= 0) {
            return -1L;
        }
        long center = incoming.occurredAt > 0 ? incoming.occurredAt : System.currentTimeMillis();
        long window = windowMs > 0 ? windowMs : 300000L;
        SQLiteDatabase db = getWritableDatabase();
        Transaction match = null;
        try (Cursor cursor = db.query(
                "transactions", null,
                "account_name=? AND type=? AND amount_cents=? AND occurred_at>=? AND occurred_at<=? AND confirm_status<>2",
                new String[]{
                        incoming.accountName,
                        incoming.type == null ? "" : incoming.type,
                        String.valueOf(incoming.amountCents),
                        String.valueOf(center - window),
                        String.valueOf(center + window)
                },
                null, null, "occurred_at DESC", "1")) {
            if (cursor.moveToFirst()) {
                match = fromCursor(cursor);
            }
        }
        if (match == null) {
            return -1L;
        }
        ContentValues values = new ContentValues();
        boolean changed = false;
        String incomingMerchant = incoming.merchant == null ? "" : incoming.merchant.trim();
        String matchMerchant = match.merchant == null ? "" : match.merchant.trim();
        if (incomingMerchant.length() > matchMerchant.length()) {
            values.put("merchant", incomingMerchant);
            changed = true;
        }
        String matchNote = match.note == null ? "" : match.note.trim();
        String mergedNote = appendText(match.note, incoming.note);
        if (!mergedNote.equals(matchNote)) {
            values.put("note", mergedNote);
            changed = true;
        }
        String matchRawText = match.rawText == null ? "" : match.rawText.trim();
        String mergedRawText = appendText(match.rawText, incoming.rawText);
        if (!mergedRawText.equals(matchRawText)) {
            values.put("raw_text", mergedRawText);
            changed = true;
        }
        if (changed) {
            values.put("updated_at", System.currentTimeMillis());
            db.update("transactions", values, "id=? AND confirm_status<>2",
                    new String[]{String.valueOf(match.id)});
        }
        return match.id;
    }

    List<SmartHabit> querySmartHabits(String merchantKey, int timeSlot, int amountBucket) {
        ArrayList<SmartHabit> results = new ArrayList<>();
        String key = merchantKey == null ? "" : merchantKey.trim();
        String sql = "SELECT id, merchant_key, time_slot, amount_bucket, category, purpose_tag, hit_count, last_used_at, "
                + "((CASE WHEN merchant_key=? THEN 4 ELSE 0 END)"
                + " + (CASE WHEN time_slot=? THEN 2 ELSE 0 END)"
                + " + (CASE WHEN amount_bucket=? THEN 2 ELSE 0 END)) AS score "
                + "FROM smart_habits "
                + "WHERE merchant_key=? OR merchant_key='' OR time_slot=? OR amount_bucket=? "
                + "ORDER BY score DESC, hit_count DESC, last_used_at DESC, id DESC";
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, new String[]{
                key, String.valueOf(timeSlot), String.valueOf(amountBucket),
                key, String.valueOf(timeSlot), String.valueOf(amountBucket)
        })) {
            while (cursor.moveToNext()) {
                SmartHabit habit = new SmartHabit();
                habit.id = cursor.getLong(cursor.getColumnIndexOrThrow("id"));
                habit.merchantKey = cursor.getString(cursor.getColumnIndexOrThrow("merchant_key"));
                habit.timeSlot = cursor.getInt(cursor.getColumnIndexOrThrow("time_slot"));
                habit.amountBucket = cursor.getInt(cursor.getColumnIndexOrThrow("amount_bucket"));
                habit.category = cursor.getString(cursor.getColumnIndexOrThrow("category"));
                habit.purposeTag = cursor.getString(cursor.getColumnIndexOrThrow("purpose_tag"));
                habit.hitCount = cursor.getInt(cursor.getColumnIndexOrThrow("hit_count"));
                habit.lastUsedAt = cursor.getLong(cursor.getColumnIndexOrThrow("last_used_at"));
                results.add(habit);
            }
        }
        return results;
    }

    void recordSmartHabit(String merchantKey, int timeSlot, int amountBucket, String category, String purposeTag) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            recordHabitOn(db, merchantKey == null ? "" : merchantKey.trim(), timeSlot, amountBucket,
                    category, purposeTag, System.currentTimeMillis());
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    BudgetProgress currentMonthBudgetProgress(String category, long nowMs) {
        long now = nowMs > 0 ? nowMs : System.currentTimeMillis();
        long[] range = monthRange(now);
        String cleanCategory = category == null ? "" : category.trim();
        boolean total = cleanCategory.length() == 0 || TOTAL_BUDGET_CATEGORY.equals(cleanCategory);
        SQLiteDatabase db = getReadableDatabase();
        Budget budget = findCurrentBudget(db, total ? TOTAL_BUDGET_CATEGORY : cleanCategory,
                range[0], range[1], total);
        long spent = total
                ? sumBetween("expense", range[0], range[1])
                : categoryExpenseBetween(cleanCategory, range[0], range[1]);
        BudgetProgress progress = new BudgetProgress();
        progress.budgetCents = budget == null ? 0 : budget.amountCents;
        progress.spentCents = spent;
        progress.remainingCents = progress.budgetCents - spent;
        if (progress.budgetCents <= 0) {
            progress.percent = 0;
        } else {
            long percent = Math.round(spent * 100.0 / progress.budgetCents);
            progress.percent = percent > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) percent;
        }
        progress.overBudget = progress.budgetCents > 0 && spent > progress.budgetCents;
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(now);
        int dayOfMonth = calendar.get(Calendar.DAY_OF_MONTH);
        int lastDay = calendar.getActualMaximum(Calendar.DAY_OF_MONTH);
        progress.daysLeft = Math.max(1, lastDay - dayOfMonth + 1);
        progress.dailyAllowanceCents = progress.remainingCents > 0
                ? progress.remainingCents / progress.daysLeft
                : 0;
        return progress;
    }

    int exportCsv(OutputStream out, long fromMs, long toMs) throws IOException {
        if (out == null) {
            throw new IOException("output stream is null");
        }
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA);
        Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
        writer.write('\uFEFF');
        writer.write("时间,类型,金额,分类,商户,备注,账户,目标账户,来源,标签,确认标签,确认状态\r\n");
        int count = 0;
        String sql = "SELECT occurred_at, type, amount_cents, category, merchant, note, account_name, "
                + "target_account, source_app, tags, confirm_tag, confirm_status FROM transactions "
                + "WHERE occurred_at>=? AND occurred_at<? AND confirm_status<>2 ORDER BY occurred_at ASC, id ASC";
        try (Cursor cursor = getReadableDatabase().rawQuery(sql,
                new String[]{String.valueOf(fromMs), String.valueOf(toMs)})) {
            while (cursor.moveToNext()) {
                StringBuilder row = new StringBuilder();
                row.append(csvField(format.format(new Date(cursor.getLong(0))))).append(',');
                row.append(csvField(typeLabel(cursor.getString(1)))).append(',');
                row.append(csvField(PaymentParser.formatMoney(cursor.getLong(2)))).append(',');
                row.append(csvField(cursor.getString(3))).append(',');
                row.append(csvField(cursor.getString(4))).append(',');
                row.append(csvField(cursor.getString(5))).append(',');
                row.append(csvField(cursor.getString(6))).append(',');
                row.append(csvField(cursor.getString(7))).append(',');
                row.append(csvField(cursor.getString(8))).append(',');
                row.append(csvField(cursor.getString(9))).append(',');
                row.append(csvField(cursor.getString(10))).append(',');
                row.append(csvField(confirmStatusLabel(cursor.getInt(11))));
                row.append("\r\n");
                writer.write(row.toString());
                count++;
            }
        }
        writer.flush();
        return count;
    }

    static int computeTimeSlot(long millis) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(millis);
        int hour = calendar.get(Calendar.HOUR_OF_DAY);
        if (hour >= 5 && hour < 10) {
            return 0;
        }
        if (hour >= 10 && hour < 14) {
            return 1;
        }
        if (hour >= 14 && hour < 17) {
            return 2;
        }
        if (hour >= 17 && hour < 21) {
            return 3;
        }
        return 4;
    }

    static int computeAmountBucket(long amountCents) {
        long amount = Math.abs(amountCents);
        if (amount <= 500) {
            return 0;
        }
        if (amount <= 1500) {
            return 1;
        }
        if (amount <= 3500) {
            return 2;
        }
        if (amount <= 10000) {
            return 3;
        }
        return 4;
    }

    static String normalizeMerchantKey(String merchant, String sourceApp) {
        String key = normalizeMerchantText(merchant);
        if (key.length() == 0) {
            key = normalizeMerchantText(sourceApp);
        }
        return key.length() > 48 ? key.substring(0, 48) : key;
    }

    private static String normalizeMerchantText(String value) {
        String text = value == null ? "" : value.trim().toLowerCase(Locale.CHINA);
        if (text.length() == 0) {
            return "";
        }
        StringBuilder builder = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                builder.append(c);
            }
        }
        String cleaned = builder.toString();
        String[] suffixes = new String[]{"有限责任公司", "股份有限公司", "有限公司", "公司", "旗舰店", "专营店", "官方店"};
        for (String suffix : suffixes) {
            if (cleaned.endsWith(suffix) && cleaned.length() > suffix.length()) {
                cleaned = cleaned.substring(0, cleaned.length() - suffix.length());
                break;
            }
        }
        return cleaned;
    }

    private void recordHabitOn(SQLiteDatabase db, String merchantKey, int timeSlot, int amountBucket,
            String category, String purposeTag, long now) {
        String key = merchantKey == null ? "" : merchantKey.trim();
        String cat = category == null ? "" : category;
        String tag = purposeTag == null ? "" : purposeTag;
        ContentValues values = new ContentValues();
        values.put("merchant_key", key);
        values.put("time_slot", timeSlot);
        values.put("amount_bucket", amountBucket);
        values.put("category", cat);
        values.put("purpose_tag", tag);
        values.put("hit_count", 1);
        values.put("last_used_at", now);
        long id = db.insertWithOnConflict("smart_habits", null, values, SQLiteDatabase.CONFLICT_IGNORE);
        if (id == -1L) {
            db.execSQL("UPDATE smart_habits SET hit_count=hit_count+1, last_used_at=?, category=?, purpose_tag=? "
                            + "WHERE merchant_key=? AND time_slot=? AND amount_bucket=? AND purpose_tag=?",
                    new Object[]{now, cat, tag, key, timeSlot, amountBucket, tag});
        }
    }

    private Budget findCurrentBudget(SQLiteDatabase db, String category, long startMillis, long endMillis, boolean total) {
        String where = "period='month' AND start_at<=? AND end_at>? AND "
                + (total ? "(category IS NULL OR category='' OR category=?)" : "category=?");
        String[] args = total
                ? new String[]{String.valueOf(startMillis), String.valueOf(endMillis), category}
                : new String[]{String.valueOf(startMillis), String.valueOf(endMillis), category};
        try (Cursor cursor = db.query("budgets", null, where, args, null, null, "start_at DESC", "1")) {
            if (cursor.moveToFirst()) {
                Budget budget = new Budget();
                budget.id = cursor.getLong(cursor.getColumnIndexOrThrow("id"));
                budget.period = cursor.getString(cursor.getColumnIndexOrThrow("period"));
                budget.category = cursor.getString(cursor.getColumnIndexOrThrow("category"));
                budget.amountCents = cursor.getLong(cursor.getColumnIndexOrThrow("amount_cents"));
                budget.startAt = cursor.getLong(cursor.getColumnIndexOrThrow("start_at"));
                budget.endAt = cursor.getLong(cursor.getColumnIndexOrThrow("end_at"));
                budget.alertThreshold = cursor.getInt(cursor.getColumnIndexOrThrow("alert_threshold"));
                return budget;
            }
        }
        return null;
    }

    private Transaction transactionById(SQLiteDatabase db, long id) {
        try (Cursor cursor = db.query("transactions", null, "id=?",
                new String[]{String.valueOf(id)}, null, null, null, "1")) {
            if (cursor.moveToFirst()) {
                return fromCursor(cursor);
            }
        }
        return null;
    }

    private static String csvField(String value) {
        String text = value == null ? "" : value;
        if (text.indexOf(',') >= 0 || text.indexOf('"') >= 0
                || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }

    private static String typeLabel(String type) {
        if ("expense".equals(type)) return "支出";
        if ("income".equals(type)) return "收入";
        if ("transfer".equals(type)) return "转账";
        if ("refund".equals(type)) return "退款";
        if ("adjustment".equals(type)) return "平账";
        return type == null ? "" : type;
    }

    private static String confirmStatusLabel(int status) {
        if (status == Transaction.CONFIRM_PENDING) return "待确认";
        if (status == Transaction.CONFIRM_IGNORED) return "已忽略";
        return "已确认";
    }

    private static long[] monthRange(long millis) {
        Calendar start = Calendar.getInstance();
        start.setTimeInMillis(millis);
        start.set(Calendar.DAY_OF_MONTH, 1);
        start.set(Calendar.HOUR_OF_DAY, 0);
        start.set(Calendar.MINUTE, 0);
        start.set(Calendar.SECOND, 0);
        start.set(Calendar.MILLISECOND, 0);
        Calendar end = (Calendar) start.clone();
        end.add(Calendar.MONTH, 1);
        return new long[]{start.getTimeInMillis(), end.getTimeInMillis()};
    }

    List<Transaction> transactionsBetween(long startMillis, long endMillis) {
        return between(startMillis, endMillis);
    }

    static final class SmartHabit {
        long id;
        String merchantKey;
        int timeSlot;
        int amountBucket;
        String category;
        String purposeTag;
        int hitCount;
        long lastUsedAt;
    }

    static final class BudgetProgress {
        long budgetCents;
        long spentCents;
        long remainingCents;
        long dailyAllowanceCents;
        int daysLeft;
        int percent;
        boolean overBudget;
    }

    List<AutoRecordLog> autoLogs(int limit) {
        ArrayList<AutoRecordLog> results = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "auto_record_logs", null, null, null, null, null, "created_at DESC", String.valueOf(limit))) {
            int txIdIdx = cursor.getColumnIndex("tx_id");
            int accIdx = cursor.getColumnIndex("account_name");
            int dedupeIdx = cursor.getColumnIndex("dedupe_key");
            while (cursor.moveToNext()) {
                AutoRecordLog log = new AutoRecordLog();
                log.id = cursor.getLong(cursor.getColumnIndexOrThrow("id"));
                log.status = cursor.getString(cursor.getColumnIndexOrThrow("status"));
                log.sourceApp = cursor.getString(cursor.getColumnIndexOrThrow("source_app"));
                log.rawText = cursor.getString(cursor.getColumnIndexOrThrow("raw_text"));
                log.message = cursor.getString(cursor.getColumnIndexOrThrow("message"));
                log.amountCents = cursor.getLong(cursor.getColumnIndexOrThrow("amount_cents"));
                log.createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at"));
                log.txId = txIdIdx >= 0 ? cursor.getLong(txIdIdx) : 0L;
                log.accountName = accIdx >= 0 ? cursor.getString(accIdx) : "";
                log.dedupeKey = dedupeIdx >= 0 ? cursor.getString(dedupeIdx) : "";
                results.add(log);
            }
        }
        return results;
    }

    void logAutoRecord(String status, String sourceApp, String rawText, String message, long amountCents) {
        logAutoRecord(status, sourceApp, rawText, message, amountCents, 0L, "", "");
    }

    void logAutoRecord(String status, String sourceApp, String rawText, String message,
                       long amountCents, long txId, String accountName, String dedupeKey) {
        ContentValues values = new ContentValues();
        values.put("status", status);
        values.put("source_app", sourceApp);
        values.put("raw_text", rawText);
        values.put("message", message);
        values.put("amount_cents", amountCents);
        values.put("created_at", System.currentTimeMillis());
        values.put("tx_id", txId);
        values.put("account_name", accountName == null ? "" : accountName);
        values.put("dedupe_key", dedupeKey == null ? "" : dedupeKey);
        getWritableDatabase().insert("auto_record_logs", null, values);
    }

    Transaction findTransactionForLog(AutoRecordLog log) {
        if (log == null) return null;
        if (log.txId > 0) {
            return transactionById(log.txId);
        }
        if (log.amountCents <= 0 || log.rawText == null || log.rawText.trim().length() == 0) {
            return null;
        }
        long start = log.createdAt - 120000L;
        long end = log.createdAt + 120000L;
        Transaction matched = null;
        int matchCount = 0;
        try (Cursor c = getReadableDatabase().query("transactions", null,
                "amount_cents=? AND created_at>=? AND created_at<=? AND confirm_status<>2",
                new String[]{String.valueOf(log.amountCents), String.valueOf(start), String.valueOf(end)},
                null, null, "created_at DESC", "5")) {
            while (c.moveToNext()) {
                Transaction tx = fromCursor(c);
                String raw = tx.rawText == null ? "" : tx.rawText;
                if (raw.contains(log.rawText.trim()) || log.rawText.trim().contains(raw) && raw.length() > 0) {
                    matched = tx;
                    matchCount++;
                }
            }
        }
        return matchCount == 1 ? matched : null;
    }

    private void normalizeTransaction(Transaction transaction) {
        long now = System.currentTimeMillis();
        if (transaction.sourceApp == null) transaction.sourceApp = "";
        if (transaction.accountName == null) transaction.accountName = "";
        if (transaction.targetAccountName == null) transaction.targetAccountName = "";
        if (transaction.category == null) transaction.category = "";
        if (transaction.merchant == null) transaction.merchant = "";
        if (transaction.note == null) transaction.note = "";
        if (transaction.tags == null) transaction.tags = "";
        if (transaction.rawText == null) transaction.rawText = "";
        if (transaction.notificationKey == null || transaction.notificationKey.length() == 0) {
            transaction.notificationKey = "manual:" + now;
        }
        if (transaction.bookId <= 0) transaction.bookId = 1;
        if (transaction.occurredAt <= 0) transaction.occurredAt = now;
        if (transaction.createdAt <= 0) transaction.createdAt = now;
        if (transaction.updatedAt <= 0) transaction.updatedAt = now;
        if (transaction.confirmTag == null) transaction.confirmTag = "";
        if (transaction.confirmStatus != Transaction.CONFIRM_PENDING
                && transaction.confirmStatus != Transaction.CONFIRM_CONFIRMED
                && transaction.confirmStatus != Transaction.CONFIRM_IGNORED) {
            transaction.confirmStatus = Transaction.CONFIRM_CONFIRMED;
        }
        if (transaction.confirmStatus == Transaction.CONFIRM_CONFIRMED && transaction.confirmedAt <= 0) {
            transaction.confirmedAt = now;
        } else if (transaction.confirmStatus == Transaction.CONFIRM_PENDING) {
            transaction.confirmedAt = 0L;
        }
    }

    private ContentValues transactionValues(Transaction transaction) {
        ContentValues values = new ContentValues();
        values.put("type", transaction.type);
        values.put("amount_cents", transaction.amountCents);
        values.put("source_app", transaction.sourceApp);
        values.put("account_name", transaction.accountName);
        values.put("target_account", transaction.targetAccountName);
        values.put("category", transaction.category);
        values.put("merchant", transaction.merchant);
        values.put("note", transaction.note);
        values.put("tags", transaction.tags);
        values.put("raw_text", transaction.rawText);
        values.put("notification_key", transaction.notificationKey);
        values.put("book_id", transaction.bookId);
        values.put("is_reimbursement", transaction.reimbursement ? 1 : 0);
        values.put("refund_original_id", transaction.refundOriginalId);
        values.put("occurred_at", transaction.occurredAt);
        values.put("created_at", transaction.createdAt);
        values.put("updated_at", transaction.updatedAt);
        values.put("confirm_status", transaction.confirmStatus);
        values.put("confirm_tag", transaction.confirmTag);
        values.put("confirmed_at", transaction.confirmedAt);
        return values;
    }

    private void applyTransactionToAccount(SQLiteDatabase db, Transaction transaction) {
        applyTransactionToAccount(db, transaction, 1);
    }

    private void applyTransactionToAccount(SQLiteDatabase db, Transaction transaction, int direction) {
        if (transaction.accountName == null
                || transaction.accountName.length() == 0
                || "未确认账户".equals(transaction.accountName)
                || "adjustment".equals(transaction.type)) {
            return;
        }
        ensureAccount(db, transaction.accountName);
        if ("transfer".equals(transaction.type)) {
            String toAccount = transaction.targetAccountName.length() > 0 ? transaction.targetAccountName : transaction.merchant;
            if (toAccount != null && toAccount.length() > 0 && !transaction.accountName.equals(toAccount)) {
                ensureAccount(db, toAccount);
                db.execSQL("UPDATE accounts SET balance_cents=balance_cents-? WHERE name=?",
                        new Object[]{transaction.amountCents * direction, transaction.accountName});
                db.execSQL("UPDATE accounts SET balance_cents=balance_cents+? WHERE name=?",
                        new Object[]{transaction.amountCents * direction, toAccount});
            }
            return;
        }
        long delta = 0;
        if ("income".equals(transaction.type)) {
            delta = transaction.amountCents;
        } else if ("expense".equals(transaction.type)) {
            delta = -transaction.amountCents;
        } else if ("refund".equals(transaction.type)) {
            delta = transaction.amountCents;
        }
        if (delta != 0) {
            db.execSQL("UPDATE accounts SET balance_cents=balance_cents+? WHERE name=?",
                    new Object[]{delta * direction, transaction.accountName});
        }
    }

    private void ensureAccount(SQLiteDatabase db, String accountName) {
        if (accountName == null || accountName.length() == 0 || "未确认账户".equals(accountName)) {
            return;
        }
        ContentValues values = new ContentValues();
        values.put("name", accountName);
        values.put("kind", "asset");
        values.put("account_type", "asset");
        values.put("currency", "CNY");
        values.put("include_in_total", 1);
        values.put("is_active", 1);
        values.put("balance_cents", 0);
        values.put("sort_order", 99);
        values.put("created_at", System.currentTimeMillis());
        db.insertWithOnConflict("accounts", null, values, SQLiteDatabase.CONFLICT_IGNORE);
    }

    private long accountBalance(SQLiteDatabase db, String accountName) {
        try (Cursor cursor = db.query(
                "accounts", new String[]{"balance_cents"}, "name=?",
                new String[]{accountName}, null, null, null, "1")) {
            if (cursor.moveToFirst()) {
                return cursor.getLong(0);
            }
        }
        return 0;
    }

    private static boolean looksLikeInternalTransferOut(String text, String toAccount) {
        String raw = text == null ? "" : text;
        if (containsAny(raw, "微信", "财付通", "支付宝", "淘宝", "天猫", "美团", "饿了么", "外卖", "商户")) {
            return false;
        }
        return containsAny(raw, "跨行", "转账", "代扣", "网络支付", toAccount)
                && containsAny(raw, "银行", "银行卡", "支出", "扣款", "转出", "付款", "支付");
    }

    private static boolean isKnownBankName(String name) {
        String value = name == null ? "" : name;
        return value.endsWith("银行")
                || "中国银行".equals(value)
                || "交通银行".equals(value)
                || "招商银行".equals(value)
                || "浙商银行".equals(value);
    }

    private static String appendText(String current, String addition) {
        String left = current == null ? "" : current.trim();
        String right = addition == null ? "" : addition.trim();
        if (right.length() == 0 || left.contains(right)) {
            return left;
        }
        if (left.length() == 0) {
            return right;
        }
        return left + " " + right;
    }

    private static boolean containsAny(String text, String... values) {
        if (text == null) {
            return false;
        }
        for (String value : values) {
            if (value != null && value.length() > 0 && text.contains(value)) {
                return true;
            }
        }
        return false;
    }

    private static Transaction fromCursor(Cursor cursor) {
        Transaction transaction = new Transaction();
        transaction.id = cursor.getLong(cursor.getColumnIndexOrThrow("id"));
        transaction.type = cursor.getString(cursor.getColumnIndexOrThrow("type"));
        transaction.amountCents = cursor.getLong(cursor.getColumnIndexOrThrow("amount_cents"));
        transaction.sourceApp = cursor.getString(cursor.getColumnIndexOrThrow("source_app"));
        transaction.accountName = cursor.getString(cursor.getColumnIndexOrThrow("account_name"));
        transaction.targetAccountName = cursor.getString(cursor.getColumnIndexOrThrow("target_account"));
        transaction.category = cursor.getString(cursor.getColumnIndexOrThrow("category"));
        transaction.merchant = cursor.getString(cursor.getColumnIndexOrThrow("merchant"));
        transaction.note = cursor.getString(cursor.getColumnIndexOrThrow("note"));
        transaction.tags = cursor.getString(cursor.getColumnIndexOrThrow("tags"));
        transaction.rawText = cursor.getString(cursor.getColumnIndexOrThrow("raw_text"));
        transaction.notificationKey = cursor.getString(cursor.getColumnIndexOrThrow("notification_key"));
        transaction.bookId = cursor.getLong(cursor.getColumnIndexOrThrow("book_id"));
        transaction.reimbursement = cursor.getInt(cursor.getColumnIndexOrThrow("is_reimbursement")) == 1;
        transaction.refundOriginalId = cursor.getLong(cursor.getColumnIndexOrThrow("refund_original_id"));
        transaction.occurredAt = cursor.getLong(cursor.getColumnIndexOrThrow("occurred_at"));
        transaction.createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at"));
        transaction.updatedAt = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at"));
        int confirmStatusIndex = cursor.getColumnIndex("confirm_status");
        if (confirmStatusIndex >= 0) {
            transaction.confirmStatus = cursor.getInt(confirmStatusIndex);
        }
        int confirmTagIndex = cursor.getColumnIndex("confirm_tag");
        if (confirmTagIndex >= 0) {
            String tag = cursor.getString(confirmTagIndex);
            transaction.confirmTag = tag == null ? "" : tag;
        }
        int confirmedAtIndex = cursor.getColumnIndex("confirmed_at");
        if (confirmedAtIndex >= 0) {
            transaction.confirmedAt = cursor.getLong(confirmedAtIndex);
        }
        return transaction;
    }

    static long[] currentMonthRange() {
        Calendar start = Calendar.getInstance();
        start.set(Calendar.DAY_OF_MONTH, 1);
        start.set(Calendar.HOUR_OF_DAY, 0);
        start.set(Calendar.MINUTE, 0);
        start.set(Calendar.SECOND, 0);
        start.set(Calendar.MILLISECOND, 0);
        Calendar end = (Calendar) start.clone();
        end.add(Calendar.MONTH, 1);
        return new long[]{start.getTimeInMillis(), end.getTimeInMillis()};
    }

    static String formatDateTime(long millis) {
        return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date(millis));
    }

    static String formatDate(long millis) {
        return new SimpleDateFormat("yyyy.MM.dd E", Locale.CHINA).format(new Date(millis));
    }

    static String formatMoneySigned(long cents) {
        String sign = cents < 0 ? "-" : "";
        return sign + PaymentParser.formatMoney(Math.abs(cents));
    }
}
