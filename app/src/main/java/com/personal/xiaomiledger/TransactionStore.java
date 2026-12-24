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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

final class TransactionStore extends SQLiteOpenHelper {
    private static final String DB_NAME = "personal_ledger.db";
    private static final int DB_VERSION = 13;
    private static final String TOTAL_BUDGET_CATEGORY = "\u603b\u9884\u7b97";
    static final String INVESTMENT_FUND_ACCOUNT = "京东基金";
    static final String INVESTMENT_GOLD_ACCOUNT = "黄金交易池";
    static final String ALIPAY_BALANCE_ACCOUNT = "支付宝余额";
    static final String GOLD_PROFIT_CATEGORY = "黄金收益";
    static final String GOLD_PROFIT_KEY_PREFIX = "gold:profit:";
    static final String DEFAULT_YUEBAO_CODE = "000687";
    static final String DEFAULT_YUEBAO_NAME = "南方薪金宝货币市场基金";
    private static final String LEGACY_GOLD_ACCOUNT = "京东黄金";
    private static final String ZHESHANG_BANK_ACCOUNT = "浙商银行";
    private static final String DEFAULT_GOLD_SKU = "1961543816";
    private static final AtomicLong KEY_SEQ = new AtomicLong(0L);

    static boolean isGoldProfitTransaction(Transaction tx) {
        return tx != null && tx.notificationKey != null
                && tx.notificationKey.startsWith(GOLD_PROFIT_KEY_PREFIX);
    }

    static long goldParentSellTxId(Transaction tx) {
        if (!isGoldProfitTransaction(tx)) return -1L;
        String suffix = tx.notificationKey.substring(GOLD_PROFIT_KEY_PREFIX.length());
        try {
            return Long.parseLong(suffix);
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }

    static String uniqueKey(String prefix) {
        return prefix + ":" + System.currentTimeMillis() + ":" + KEY_SEQ.incrementAndGet();
    }

    static boolean isDerivedInvestmentAccount(String name) {
        return INVESTMENT_FUND_ACCOUNT.equals(name)
                || INVESTMENT_GOLD_ACCOUNT.equals(name)
                || LEGACY_GOLD_ACCOUNT.equals(name);
    }

    static final class GoldTradeResult {
        long transactionId;
        boolean success;
        boolean duplicate;
        double grams;
        long matchedCostCents;
        long realizedProfitCents;
        String matchedLotDesc = "";
        String errorMessage;

        static GoldTradeResult ok(long txId, double grams) {
            return ok(txId, grams, 0L, 0L, "");
        }

        static GoldTradeResult ok(long txId, double grams, long matchedCostCents,
                                  long realizedProfitCents, String matchedLotDesc) {
            GoldTradeResult r = new GoldTradeResult();
            r.transactionId = txId;
            r.success = true;
            r.grams = grams;
            r.matchedCostCents = matchedCostCents;
            r.realizedProfitCents = realizedProfitCents;
            r.matchedLotDesc = matchedLotDesc == null ? "" : matchedLotDesc;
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

    static final class GoldSellPreview {
        boolean ok;
        long matchedCostCents;
        long realizedProfitCents;
        String matchedLotDesc = "";
        String errorMessage = "";
    }

    static final class GoldDeductionResult {
        boolean ok;
        long matchedCostCents;
        String matchedDesc = "";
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

    static final class YuebaoSyncResult {
        final boolean updated;
        final int settledDays;
        final long addedCents;
        final boolean baselined;
        final String latestDate;
        final long lastTransactionId;

        YuebaoSyncResult(boolean updated, int settledDays, long addedCents,
                         boolean baselined, String latestDate, long lastTransactionId) {
            this.updated = updated;
            this.settledDays = settledDays;
            this.addedCents = addedCents;
            this.baselined = baselined;
            this.latestDate = latestDate == null ? "" : latestDate;
            this.lastTransactionId = lastTransactionId;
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
            seedDefaultYuebao(db);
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
        if (oldVersion < 12) {
            db.beginTransaction();
            try {
                seedDefaultYuebao(db);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }
        if (oldVersion < 13) {
            db.beginTransaction();
            try {
                safeAddColumn(db, "gold_trades", "matched_cost_cents INTEGER NOT NULL DEFAULT 0");
                safeAddColumn(db, "gold_trades", "realized_profit_cents INTEGER NOT NULL DEFAULT 0");
                safeAddColumn(db, "gold_trades", "matched_lot_desc TEXT NOT NULL DEFAULT ''");
                safeAddColumn(db, "gold_trades", "preferred_lot_id INTEGER NOT NULL DEFAULT 0");
                insertCategory(db, GOLD_PROFIT_CATEGORY, "income", "", "金", 7);
                for (InvestmentHolding g : queryInvestments(db, "gold")) {
                    replayGoldHolding(db, g.id);
                }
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
                "matched_cost_cents INTEGER NOT NULL DEFAULT 0," +
                "realized_profit_cents INTEGER NOT NULL DEFAULT 0," +
                "matched_lot_desc TEXT NOT NULL DEFAULT ''," +
                "preferred_lot_id INTEGER NOT NULL DEFAULT 0," +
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
        String[] income = new String[]{"工资", "生活费", "收红包", "外快", "股票基金", GOLD_PROFIT_CATEGORY, "其它"};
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

    private void seedDefaultYuebao(SQLiteDatabase db) {
        long count = 0;
        try (Cursor cursor = db.rawQuery(
                "SELECT COUNT(*) FROM investment_holdings WHERE asset_type='yuebao'", null)) {
            if (cursor.moveToFirst()) {
                count = cursor.getLong(0);
            }
        }
        if (count > 0) {
            return;
        }
        ensureAssetAccountExists(db, ALIPAY_BALANCE_ACCOUNT, 6);
        long alipayCents = accountBalance(db, ALIPAY_BALANCE_ACCOUNT);
        // 首次安装/升级时 price_date 留空，首次联网刷新自动对齐最新净值日为基准，绝不追溯重算已含收益
        insertInvestmentSeed(db, "yuebao", DEFAULT_YUEBAO_CODE, DEFAULT_YUEBAO_NAME,
                Math.max(0L, alipayCents) / 100.0, 1.0, 0.0, 0.2475, 0.9020, "");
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
            applyTransactionToAccount(db, transaction);
            if (involvesDerivedInvestmentAccount(transaction)) {
                syncInvestmentAccountBalances(db);
            }
            db.setTransactionSuccessful();
            transaction.id = result;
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
        db.beginTransaction();
        try {
            Transaction old = transactionById(db, transaction.id);
            if (old == null) {
                return false;
            }
            if (old.confirmStatus == Transaction.CONFIRM_IGNORED
                    || transaction.confirmStatus == Transaction.CONFIRM_IGNORED
                    || isGoldProfitTransaction(old)) {
                return false;
            }
            if (isPreRebaseGoldTrade(db, old.id)
                    && (old.amountCents != transaction.amountCents
                    || old.occurredAt != transaction.occurredAt
                    || !safeStr(old.type).equals(safeStr(transaction.type)))) {
                return false;
            }
            normalizeTransaction(transaction);
            transaction.createdAt = old.createdAt;
            transaction.notificationKey = old.notificationKey;
            applyTransactionToAccount(db, old, -1);
            int rows = db.update("transactions", transactionValues(transaction), "id=?",
                    new String[]{String.valueOf(transaction.id)});
            if (rows > 0) {
                applyTransactionToAccount(db, transaction, 1);
                if (!syncGoldTradeOnUpdate(db, old, transaction)) {
                    return false;
                }
                if (involvesDerivedInvestmentAccount(old) || involvesDerivedInvestmentAccount(transaction)) {
                    syncInvestmentAccountBalances(db);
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

    boolean isGoldTradeTransaction(long txId) {
        if (txId <= 0) return false;
        try (Cursor cursor = getReadableDatabase().query(
                "gold_trades", new String[]{"id"}, "tx_id=?",
                new String[]{String.valueOf(txId)}, null, null, null, "1")) {
            return cursor.moveToFirst();
        }
    }

    /**
     * 将已有支出/收入账单原子转换为「内部转账（不计入本月收支）」：
     * - syncTargetBalance = true：同时回滚原账单并按转账同步更新转出/转入双方余额；
     * - syncTargetBalance = false：仅核对原账户差额，不重复增减对方账户（适用于用户已手动平账对方账户的场景）。
     */
    boolean updateTransactionToTransfer(long id, String fromAccount, String toAccount, long amountCents,
                                        String sourceApp, String merchant, String note, boolean syncTargetBalance) {
        if (id <= 0 || amountCents <= 0
                || fromAccount == null || toAccount == null
                || fromAccount.trim().isEmpty() || toAccount.trim().isEmpty()
                || "未确认账户".equals(fromAccount) || "未确认账户".equals(toAccount)
                || isDerivedInvestmentAccount(fromAccount) || isDerivedInvestmentAccount(toAccount)
                || fromAccount.trim().equals(toAccount.trim())) {
            return false;
        }
        String cleanFrom = fromAccount.trim();
        String cleanTo = toAccount.trim();
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Transaction old = transactionById(db, id);
            if (old == null || old.confirmStatus == Transaction.CONFIRM_IGNORED
                    || "adjustment".equals(old.type)) {
                return false;
            }
            if (hasGoldTradeByTxId(db, id)) {
                return false;
            }
            long now = System.currentTimeMillis();
            Transaction updated = new Transaction();
            updated.id = old.id;
            updated.type = "transfer";
            updated.amountCents = amountCents;
            updated.sourceApp = (sourceApp == null || sourceApp.trim().isEmpty()) ? old.sourceApp : sourceApp.trim();
            updated.accountName = cleanFrom;
            updated.targetAccountName = cleanTo;
            updated.category = "转账";
            String tag = ALIPAY_BALANCE_ACCOUNT.equals(cleanTo)
                    ? "转入余额宝"
                    : (ALIPAY_BALANCE_ACCOUNT.equals(cleanFrom) ? "余额宝转出" : "转账");
            updated.confirmTag = tag;
            updated.tags = tag;
            updated.merchant = (merchant == null || merchant.trim().isEmpty()) ? cleanTo : merchant.trim();
            updated.note = note == null ? old.note : note;
            updated.rawText = old.rawText;
            updated.notificationKey = old.notificationKey;
            updated.bookId = old.bookId;
            updated.occurredAt = old.occurredAt;
            updated.createdAt = old.createdAt;
            updated.updatedAt = now;
            updated.confirmStatus = Transaction.CONFIRM_CONFIRMED;
            updated.confirmedAt = now;
            normalizeTransaction(updated);

            int rows = db.update("transactions", transactionValues(updated), "id=?",
                    new String[]{String.valueOf(id)});
            if (rows <= 0) {
                return false;
            }
            if (syncTargetBalance) {
                applyTransactionToAccount(db, old, -1);
                applyTransactionToAccount(db, updated, 1);
            } else if ("expense".equals(old.type)) {
                applyTransactionToAccount(db, old, -1);
                ensureAccount(db, cleanFrom);
                db.execSQL("UPDATE accounts SET balance_cents=balance_cents-? WHERE name=?",
                        new Object[]{amountCents, cleanFrom});
            } else if ("income".equals(old.type) || "refund".equals(old.type)) {
                applyTransactionToAccount(db, old, -1);
                ensureAccount(db, cleanTo);
                db.execSQL("UPDATE accounts SET balance_cents=balance_cents+? WHERE name=?",
                        new Object[]{amountCents, cleanTo});
            } else {
                applyTransactionToAccount(db, old, -1);
                applyTransactionToAccount(db, updated, 1);
            }
            if (involvesDerivedInvestmentAccount(old) || involvesDerivedInvestmentAccount(updated)) {
                syncInvestmentAccountBalances(db);
            }
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    private boolean hasGoldTradeByTxId(SQLiteDatabase db, long txId) {
        try (Cursor cursor = db.query("gold_trades", new String[]{"id"}, "tx_id=?",
                new String[]{String.valueOf(txId)}, null, null, null, "1")) {
            return cursor.moveToFirst();
        }
    }

    Transaction delete(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Transaction tx = transactionById(db, id);
            if (tx == null || isGoldProfitTransaction(tx) || isPreRebaseGoldTrade(db, id)) {
                return null;
            }
            if (tx.confirmStatus != Transaction.CONFIRM_IGNORED) {
                applyTransactionToAccount(db, tx, -1);
                if (!reverseGoldTradeByTxId(db, id, tx)) {
                    return null;
                }
                if (involvesDerivedInvestmentAccount(tx)) {
                    syncInvestmentAccountBalances(db);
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
        long oldId = tx.id;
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
                        tx.id = oldId;
                        return -1;
                    }
                } else if (involvesDerivedInvestmentAccount(tx)) {
                    syncInvestmentAccountBalances(db);
                }
                if (oldId > 0 && oldId != newId) {
                    ContentValues logUpdate = new ContentValues();
                    logUpdate.put("tx_id", newId);
                    db.update("auto_record_logs", logUpdate, "tx_id=?", new String[]{String.valueOf(oldId)});
                }
                db.setTransactionSuccessful();
            }
            return newId;
        } finally {
            db.endTransaction();
        }
    }

    private static boolean involvesDerivedInvestmentAccount(Transaction tx) {
        if (tx == null) return false;
        return isDerivedInvestmentAccount(tx.accountName) || isDerivedInvestmentAccount(tx.targetAccountName);
    }

    boolean addAccount(String name, String accountType) {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.length() == 0 || "未确认账户".equals(cleanName) || isDerivedInvestmentAccount(cleanName)) {
            return false;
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
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.insertWithOnConflict("accounts", null, values, SQLiteDatabase.CONFLICT_IGNORE);
            ContentValues update = new ContentValues();
            update.put("account_type", values.getAsString("account_type"));
            update.put("include_in_total", 1);
            update.put("is_active", 1);
            int rows = db.update("accounts", update, "name=?", new String[]{cleanName});
            db.setTransactionSuccessful();
            return rows > 0;
        } finally {
            db.endTransaction();
        }
    }

    boolean hideAccount(String name) {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.length() == 0 || "未确认账户".equals(cleanName) || isDerivedInvestmentAccount(cleanName)) {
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
        String methodField = ClassificationRules.extractPaymentMethodText(rawText);
        String scanText = !methodField.isEmpty()
                ? methodField.toLowerCase(Locale.CHINA)
                : (ClassificationRules.stripAccountNoise(rawText) + " " + (sourceApp == null ? "" : sourceApp)).toLowerCase(Locale.CHINA);
        String bestMatch = null;
        for (Account candidate : accounts()) {
            String name = candidate.name == null ? "" : candidate.name.trim();
            if (name.length() == 0 || isDerivedInvestmentAccount(name)) {
                continue;
            }
            if (scanText.contains(name.toLowerCase(Locale.CHINA))) {
                if (bestMatch == null || name.length() > bestMatch.length()) {
                    bestMatch = name;
                }
            }
        }
        return bestMatch != null ? bestMatch : account;
    }

    long setAccountBalance(String accountName, long newBalanceCents) {
        if (accountName == null || accountName.trim().length() == 0
                || "未确认账户".equals(accountName) || isDerivedInvestmentAccount(accountName)) {
            return 0L;
        }
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ensureAccount(db, accountName);
            long oldBalance = accountBalance(db, accountName);
            ContentValues values = new ContentValues();
            values.put("balance_cents", newBalanceCents);
            db.update("accounts", values, "name=?", new String[]{accountName});

            long now = System.currentTimeMillis();
            Transaction transaction = new Transaction();
            transaction.type = "adjustment";
            transaction.amountCents = Math.abs(newBalanceCents - oldBalance);
            transaction.sourceApp = "手动";
            transaction.accountName = accountName;
            transaction.category = "平账";
            transaction.merchant = accountName;
            transaction.note = "平账：" + formatMoneySigned(oldBalance) + " -> " + formatMoneySigned(newBalanceCents);
            transaction.notificationKey = uniqueKey("adjust:" + accountName);
            transaction.occurredAt = now;
            transaction.createdAt = now;
            normalizeTransaction(transaction);
            db.insertWithOnConflict("transactions", null, transactionValues(transaction), SQLiteDatabase.CONFLICT_IGNORE);
            db.setTransactionSuccessful();
            return newBalanceCents - oldBalance;
        } finally {
            db.endTransaction();
        }
    }

    long transfer(String fromAccount, String toAccount, long amountCents, String note) {
        return transfer(fromAccount, toAccount, amountCents, note, System.currentTimeMillis());
    }

    long transfer(String fromAccount, String toAccount, long amountCents, String note, long occurredAt) {
        if (fromAccount == null || toAccount == null
                || fromAccount.length() == 0 || toAccount.length() == 0
                || "未确认账户".equals(fromAccount) || "未确认账户".equals(toAccount)
                || isDerivedInvestmentAccount(fromAccount) || isDerivedInvestmentAccount(toAccount)
                || fromAccount.equals(toAccount) || amountCents <= 0) {
            return -1;
        }
        long when = occurredAt > 0 ? occurredAt : System.currentTimeMillis();
        Transaction transaction = new Transaction();
        transaction.type = "transfer";
        transaction.amountCents = amountCents;
        transaction.sourceApp = "手动";
        transaction.accountName = fromAccount;
        transaction.targetAccountName = toAccount;
        transaction.category = "转账";
        transaction.merchant = toAccount;
        transaction.note = note == null ? "" : note;
        transaction.notificationKey = uniqueKey("transfer:" + fromAccount + ":" + toAccount);
        transaction.occurredAt = when;
        return insert(transaction);
    }

    Transaction completeRecentBankTransferTo(String toAccount, ParsedPayment incomingPayment) {
        if (incomingPayment == null
                || toAccount == null
                || toAccount.length() == 0
                || "未确认账户".equals(toAccount)
                || isDerivedInvestmentAccount(toAccount)
                || incomingPayment.amountCents <= 0) {
            return null;
        }
        long occurredAt = incomingPayment.occurredAt > 0 ? incomingPayment.occurredAt : System.currentTimeMillis();
        long windowStart = occurredAt - 300000L;
        long windowEnd = occurredAt + 300000L;
        boolean walletOrTransit = "长安通互联互通卡".equals(toAccount)
                || "微信零钱".equals(toAccount)
                || "支付宝余额".equals(toAccount);
        Transaction candidate = null;
        int matchCount = 0;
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
                boolean fromWallet = ALIPAY_BALANCE_ACCOUNT.equals(tx.accountName) || "微信零钱".equals(tx.accountName);
                boolean fromBank = isKnownBankName(tx.accountName) || isKnownBankName(tx.sourceApp);
                if (!fromBank && !fromWallet) {
                    continue;
                }
                String text = ((tx.rawText == null ? "" : tx.rawText) + " " + (tx.note == null ? "" : tx.note));
                if (fromWallet) {
                    if (!isKnownBankName(toAccount)) continue;
                    String mentionedBank = ClassificationRules.matchBankInText(text);
                    if (mentionedBank != null && !mentionedBank.equals(toAccount)) continue;
                    boolean walletWithdrawToBank = containsAny(text, "提现", "转出", "余额宝转出", "零钱提现")
                            && !containsAny(text, "商户", "外卖", "扫码", "超市");
                    if (!walletWithdrawToBank) continue;
                    if (toAccount.equals(mentionedBank)) {
                        candidate = tx;
                        matchCount = 1;
                        break;
                    }
                    candidate = tx;
                    matchCount++;
                } else if (looksLikeInternalTransferOut(text, toAccount, walletOrTransit)) {
                    candidate = tx;
                    matchCount = 1;
                    break;
                }
            }
        }
        if (candidate == null || matchCount != 1) {
            return null;
        }
        candidate.type = "transfer";
        candidate.targetAccountName = toAccount;
        candidate.category = "转账";
        candidate.confirmTag = ALIPAY_BALANCE_ACCOUNT.equals(toAccount) ? "转入余额宝"
                : ("微信零钱".equals(toAccount) ? "零钱充值"
                : (ALIPAY_BALANCE_ACCOUNT.equals(candidate.accountName) ? "余额宝转出"
                : ("微信零钱".equals(candidate.accountName) ? "提现" : "转账")));
        candidate.tags = candidate.confirmTag;
        candidate.merchant = toAccount;
        candidate.note = appendText(candidate.note, incomingPayment.rawText);
        candidate.rawText = appendText(candidate.rawText, incomingPayment.rawText);
        long now = System.currentTimeMillis();
        candidate.confirmStatus = Transaction.CONFIRM_CONFIRMED;
        candidate.confirmedAt = now;
        candidate.updatedAt = now;
        return update(candidate) ? candidate : null;
    }

    /**
     * 当明确识别到「某银行卡 -> 钱包余额（如余额宝/微信零钱）」的转入通知时，
     * 优先检查该银行卡最近 5 分钟内是否已记了一笔同金额支出，若命中则原子升级为内部转账（避免重复扣款）。
     */
    Transaction completeRecentBankTransferToWallet(String expectedFromBank, String toWallet, ParsedPayment incomingPayment) {
        if (incomingPayment == null || expectedFromBank == null || expectedFromBank.isEmpty()
                || toWallet == null || toWallet.isEmpty()
                || expectedFromBank.equals(toWallet) || incomingPayment.amountCents <= 0) {
            return null;
        }
        long occurredAt = incomingPayment.occurredAt > 0 ? incomingPayment.occurredAt : System.currentTimeMillis();
        long windowStart = occurredAt - 300000L;
        long windowEnd = occurredAt + 300000L;
        boolean toAlipay = ALIPAY_BALANCE_ACCOUNT.equals(toWallet);
        Transaction candidate = null;
        try (Cursor cursor = getReadableDatabase().query(
                "transactions", null,
                "type='expense' AND amount_cents=? AND account_name=? AND occurred_at>=? AND occurred_at<=? AND confirm_status<>2",
                new String[]{
                        String.valueOf(incomingPayment.amountCents),
                        expectedFromBank,
                        String.valueOf(windowStart),
                        String.valueOf(windowEnd)
                },
                null, null, "occurred_at DESC", "8")) {
            while (cursor.moveToNext()) {
                Transaction tx = fromCursor(cursor);
                String text = ((tx.rawText == null ? "" : tx.rawText) + " " + (tx.note == null ? "" : tx.note));
                if (RecentPaymentGate.bankIsOfflinePhysicalCard(text)) continue;
                if (containsAny(text, "云闪付", "淘宝", "天猫")) continue;
                if (toAlipay && containsAny(text, "微信", "财付通")) continue;
                if (!toAlipay && containsAny(text, "支付宝", "蚂蚁", "余额宝")) continue;
                boolean matches = looksLikeInternalTransferOut(text, toWallet, true)
                        || (toAlipay && containsAny(text, "支付宝", "蚂蚁", "快捷支付", "网联", "动账提醒", "账户变动"))
                        || (!toAlipay && containsAny(text, "微信", "财付通", "快捷支付", "网联", "动账提醒", "账户变动"));
                if (matches) {
                    candidate = tx;
                    break;
                }
            }
        }
        if (candidate == null) {
            return null;
        }
        candidate.type = "transfer";
        candidate.targetAccountName = toWallet;
        candidate.category = "转账";
        candidate.confirmTag = toAlipay ? "转入余额宝" : "零钱充值";
        candidate.tags = candidate.confirmTag;
        candidate.merchant = toWallet;
        candidate.note = appendText(candidate.note, incomingPayment.rawText);
        candidate.rawText = appendText(candidate.rawText, incomingPayment.rawText);
        long now = System.currentTimeMillis();
        candidate.confirmStatus = Transaction.CONFIRM_CONFIRMED;
        candidate.confirmedAt = now;
        candidate.updatedAt = now;
        return update(candidate) ? candidate : null;
    }

    /**
     * 反向补全：钱包端先以 income 落库了同额转入（如「余额宝转入成功 ¥1000」，未写明扣款卡），
     * 银行卡「支出 ¥1000 转入余额宝」后到时，原子升级原 income 为「银行卡 -> 钱包」内部转账，防止钱包双加。
     */
    Transaction completeRecentWalletTopUpIncomeFromBank(String fromBank, String toWallet, ParsedPayment incomingPayment) {
        if (incomingPayment == null || fromBank == null || fromBank.isEmpty()
                || toWallet == null || toWallet.isEmpty()
                || fromBank.equals(toWallet) || incomingPayment.amountCents <= 0) {
            return null;
        }
        long occurredAt = incomingPayment.occurredAt > 0 ? incomingPayment.occurredAt : System.currentTimeMillis();
        long windowStart = occurredAt - 300000L;
        long windowEnd = occurredAt + 300000L;
        boolean toAlipay = ALIPAY_BALANCE_ACCOUNT.equals(toWallet);
        Transaction candidate = null;
        try (Cursor cursor = getReadableDatabase().query(
                "transactions", null,
                "type='income' AND amount_cents=? AND account_name=? AND occurred_at>=? AND occurred_at<=? AND confirm_status<>2",
                new String[]{
                        String.valueOf(incomingPayment.amountCents),
                        toWallet,
                        String.valueOf(windowStart),
                        String.valueOf(windowEnd)
                },
                null, null, "occurred_at DESC", "8")) {
            while (cursor.moveToNext()) {
                Transaction tx = fromCursor(cursor);
                String text = ((tx.rawText == null ? "" : tx.rawText) + " " + (tx.note == null ? "" : tx.note));
                String mentionedBank = ClassificationRules.matchBankInText(text);
                if (mentionedBank != null && !mentionedBank.equals(fromBank)) continue;
                boolean looksTopUp = toAlipay
                        ? (containsAny(text, "余额宝", "转入余额", "余额充值") && containsAny(text, "转入", "存入", "充值"))
                        : containsAny(text, "零钱充值", "转入零钱", "充值成功", "零钱通转入");
                if (looksTopUp) {
                    candidate = tx;
                    break;
                }
            }
        }
        if (candidate == null) {
            return null;
        }
        return upgradeIncomeToTransferFromBank(candidate.id, fromBank, incomingPayment.rawText);
    }

    /**
     * 反向补全：钱包端先以 expense 落库了同额转出/提现（如「余额宝转出成功 ¥1000」，未写明收款卡），
     * 银行卡「入账 ¥1000 支付宝提现」后到时，原子升级原 expense 为「钱包 -> 银行卡」内部转账，防止钱包双扣。
     */
    Transaction completeRecentWalletWithdrawExpenseToBank(String fromWallet, String toBank, ParsedPayment incomingPayment) {
        if (incomingPayment == null || fromWallet == null || fromWallet.isEmpty()
                || toBank == null || toBank.isEmpty()
                || fromWallet.equals(toBank) || incomingPayment.amountCents <= 0) {
            return null;
        }
        long occurredAt = incomingPayment.occurredAt > 0 ? incomingPayment.occurredAt : System.currentTimeMillis();
        long windowStart = occurredAt - 300000L;
        long windowEnd = occurredAt + 300000L;
        boolean fromAlipay = ALIPAY_BALANCE_ACCOUNT.equals(fromWallet);
        Transaction candidate = null;
        try (Cursor cursor = getReadableDatabase().query(
                "transactions", null,
                "type='expense' AND amount_cents=? AND account_name=? AND occurred_at>=? AND occurred_at<=? AND confirm_status<>2",
                new String[]{
                        String.valueOf(incomingPayment.amountCents),
                        fromWallet,
                        String.valueOf(windowStart),
                        String.valueOf(windowEnd)
                },
                null, null, "occurred_at DESC", "8")) {
            while (cursor.moveToNext()) {
                Transaction tx = fromCursor(cursor);
                String text = ((tx.rawText == null ? "" : tx.rawText) + " " + (tx.note == null ? "" : tx.note));
                String mentionedBank = ClassificationRules.matchBankInText(text);
                if (mentionedBank != null && !mentionedBank.equals(toBank)) continue;
                boolean looksWithdraw = fromAlipay
                        ? (containsAny(text, "余额宝", "支付宝", "余额") && containsAny(text, "转出", "提现"))
                        : containsAny(text, "零钱提现", "零钱转出", "提现成功", "提现到", "提现至", "转出成功");
                if (looksWithdraw && !containsAny(text, "商户", "外卖", "扫码", "超市")) {
                    candidate = tx;
                    break;
                }
            }
        }
        if (candidate == null) {
            return null;
        }
        return upgradeExpenseToTransferToBank(candidate.id, toBank, incomingPayment.rawText);
    }

    /**
     * 将先落库的钱包转入 income（如「余额宝转入成功 ¥1000」，已入账至支付宝余额）
     * 原子升级为「银行卡 -> 钱包」内部转账，仅补扣银行卡余额（不重复增加钱包余额）。
     */
    Transaction upgradeIncomeToTransferFromBank(long txId, String fromBank, String bankRawText) {
        if (txId <= 0 || fromBank == null || fromBank.trim().isEmpty()
                || "未确认账户".equals(fromBank) || isDerivedInvestmentAccount(fromBank)) {
            return null;
        }
        Transaction existing = transactionById(txId);
        if (existing == null || !"income".equals(existing.type) || existing.confirmStatus == Transaction.CONFIRM_IGNORED) {
            return null;
        }
        String toWallet = existing.accountName == null ? "" : existing.accountName;
        if (toWallet.isEmpty() || fromBank.equals(toWallet)) {
            return null;
        }
        existing.type = "transfer";
        existing.accountName = fromBank.trim();
        existing.targetAccountName = toWallet;
        existing.category = "转账";
        existing.confirmTag = ALIPAY_BALANCE_ACCOUNT.equals(toWallet) ? "转入余额宝" : "零钱充值";
        existing.tags = existing.confirmTag;
        existing.merchant = toWallet;
        existing.note = appendText(existing.note, bankRawText);
        existing.rawText = appendText(existing.rawText, bankRawText);
        existing.confirmStatus = Transaction.CONFIRM_CONFIRMED;
        existing.confirmedAt = System.currentTimeMillis();
        existing.updatedAt = existing.confirmedAt;
        return update(existing) ? transactionById(txId) : null;
    }

    /**
     * 将先落库的钱包转出/提现 expense（如「余额宝转出成功 ¥1000」，已从支付宝余额扣减）
     * 原子升级为「钱包 -> 银行卡」内部转账，仅补加银行卡余额（不重复扣减钱包余额），并移出本月支出。
     */
    Transaction upgradeExpenseToTransferToBank(long txId, String toBank, String bankRawText) {
        if (txId <= 0 || toBank == null || toBank.trim().isEmpty()
                || "未确认账户".equals(toBank) || isDerivedInvestmentAccount(toBank)) {
            return null;
        }
        Transaction existing = transactionById(txId);
        if (existing == null || !"expense".equals(existing.type) || existing.confirmStatus == Transaction.CONFIRM_IGNORED) {
            return null;
        }
        String fromWallet = existing.accountName == null ? "" : existing.accountName;
        if (fromWallet.isEmpty() || toBank.equals(fromWallet)) {
            return null;
        }
        existing.type = "transfer";
        existing.accountName = fromWallet;
        existing.targetAccountName = toBank.trim();
        existing.category = "转账";
        existing.confirmTag = ALIPAY_BALANCE_ACCOUNT.equals(fromWallet) ? "余额宝转出" : "提现";
        existing.tags = existing.confirmTag;
        existing.merchant = toBank.trim();
        existing.note = appendText(existing.note, bankRawText);
        existing.rawText = appendText(existing.rawText, bankRawText);
        existing.confirmStatus = Transaction.CONFIRM_CONFIRMED;
        existing.confirmedAt = System.currentTimeMillis();
        existing.updatedAt = existing.confirmedAt;
        return update(existing) ? transactionById(txId) : null;
    }

    /**
     * 反向内部转账配对：当转入方（另一银行卡/长安通/零钱/余额）的入账通知比转出银行卡的扣款通知早到时，
     * 将先落库的 income 原子升级为 transfer（fromAccount -> toAccount）。
     */
    Transaction completeRecentBankTransferFrom(String fromAccount, ParsedPayment outgoingPayment) {
        return completeRecentBankTransferFrom(fromAccount, null, outgoingPayment);
    }

    Transaction completeRecentBankTransferFrom(String fromAccount, String expectedToAccount, ParsedPayment outgoingPayment) {
        if (outgoingPayment == null
                || fromAccount == null
                || fromAccount.length() == 0
                || "未确认账户".equals(fromAccount)
                || isDerivedInvestmentAccount(fromAccount)
                || outgoingPayment.amountCents <= 0) {
            return null;
        }
        String cleanExpectedTo = expectedToAccount == null ? "" : expectedToAccount.trim();
        String outText = outgoingPayment.rawText == null ? "" : outgoingPayment.rawText;
        long occurredAt = outgoingPayment.occurredAt > 0 ? outgoingPayment.occurredAt : System.currentTimeMillis();
        long windowStart = occurredAt - 300000L;
        long windowEnd = occurredAt + 300000L;
        Transaction candidate = null;
        try (Cursor cursor = getReadableDatabase().query(
                "transactions", null,
                "type='income' AND amount_cents=? AND account_name<>? AND occurred_at>=? AND occurred_at<=? AND confirm_status<>2",
                new String[]{
                        String.valueOf(outgoingPayment.amountCents),
                        fromAccount,
                        String.valueOf(windowStart),
                        String.valueOf(windowEnd)
                },
                null, null, "occurred_at DESC", "8")) {
            while (cursor.moveToNext()) {
                Transaction tx = fromCursor(cursor);
                String toAccount = tx.accountName == null ? "" : tx.accountName;
                if (toAccount.isEmpty() || "未确认账户".equals(toAccount) || isDerivedInvestmentAccount(toAccount)) {
                    continue;
                }
                if (!cleanExpectedTo.isEmpty() && !cleanExpectedTo.equals(toAccount)) {
                    continue;
                }
                boolean walletOrTransit = "长安通互联互通卡".equals(toAccount)
                        || "微信零钱".equals(toAccount)
                        || "支付宝余额".equals(toAccount);
                if (!isKnownBankName(toAccount) && !walletOrTransit) {
                    continue;
                }
                String inText = ((tx.rawText == null ? "" : tx.rawText) + " " + (tx.note == null ? "" : tx.note));
                boolean explicitWalletTopUpIn = ALIPAY_BALANCE_ACCOUNT.equals(toAccount)
                        && containsAny(inText, "余额宝", "转入余额") && containsAny(inText, "转入", "存入", "充值")
                        && !RecentPaymentGate.hasConflictingOrder(inText, outText)
                        && !RecentPaymentGate.bankIsOfflinePhysicalCard(outText)
                        && !containsAny(outText, "微信", "财付通", "云闪付", "淘宝", "天猫", "消费", "美团", "星巴克", "京东", "拼多多", "抖音", "滴滴")
                        && (!SmartPurposePredictor.hasExplicitMerchant(outgoingPayment.merchant, outgoingPayment.sourceApp)
                        || containsAny(outgoingPayment.merchant, "支付宝", "余额宝", "蚂蚁", "天弘", "网商", "转账"))
                        && containsAny(outText, "支付宝", "蚂蚁", "余额宝", "快捷支付", "网联", "转账", "转出", "扣款", "支出");
                if ((looksLikeInternalTransferOut(outText, toAccount, walletOrTransit)
                        && looksLikeInternalTransferIn(inText, fromAccount, walletOrTransit))
                        || explicitWalletTopUpIn) {
                    candidate = tx;
                    break;
                }
            }
        }
        if (candidate == null) {
            return null;
        }
        String toAccount = candidate.accountName;
        candidate.type = "transfer";
        candidate.accountName = fromAccount;
        candidate.targetAccountName = toAccount;
        candidate.category = "转账";
        candidate.confirmTag = ALIPAY_BALANCE_ACCOUNT.equals(toAccount) ? "转入余额宝"
                : ("微信零钱".equals(toAccount) ? "零钱充值"
                : (ALIPAY_BALANCE_ACCOUNT.equals(fromAccount) ? "余额宝转出"
                : ("微信零钱".equals(fromAccount) ? "提现" : "转账")));
        candidate.tags = candidate.confirmTag;
        candidate.merchant = toAccount;
        candidate.note = appendText(candidate.note, outText);
        candidate.rawText = appendText(candidate.rawText, outText);
        long now = System.currentTimeMillis();
        candidate.confirmStatus = Transaction.CONFIRM_CONFIRMED;
        candidate.confirmedAt = now;
        candidate.updatedAt = now;
        return update(candidate) ? candidate : null;
    }

    /**
     * 为自动识别到的退款查找最近 30 天内最匹配的原消费账单（优先同金额 + 同商户 + 同账户，且尚未关联其他退款）。
     */
    Transaction findRefundOriginalCandidate(String accountName, long amountCents, String merchant, long occurredAt) {
        return findRefundOriginalCandidate(accountName, amountCents, merchant, occurredAt, false);
    }

    Transaction findRefundOriginalCandidate(String accountName, long amountCents, String merchant,
                                            long occurredAt, boolean redPacketHint) {
        if (amountCents <= 0) return null;
        long now = occurredAt > 0 ? occurredAt : System.currentTimeMillis();
        long start = now - 30L * 24L * 3600L * 1000L;
        long end = now + 300000L;
        String cleanMerchantKey = SmartPurposePredictor.hasExplicitMerchant(merchant, "")
                ? normalizeMerchantKey(merchant, "") : "";
        String sql = "SELECT t.* FROM transactions t "
                + "WHERE t.type='expense' AND t.confirm_status<>2 "
                + "AND t.amount_cents>=? AND t.occurred_at>=? AND t.occurred_at<=? "
                + "AND NOT EXISTS (SELECT 1 FROM transactions r WHERE r.refund_original_id=t.id AND r.confirm_status<>2) "
                + "ORDER BY t.occurred_at DESC LIMIT 80";
        Transaction best = null;
        int bestScore = 0;
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, new String[]{
                String.valueOf(amountCents), String.valueOf(start), String.valueOf(end)})) {
            while (cursor.moveToNext()) {
                Transaction cand = fromCursor(cursor);
                boolean exactAmount = cand.amountCents == amountCents;
                String candKey = SmartPurposePredictor.hasExplicitMerchant(cand.merchant, cand.sourceApp)
                        ? normalizeMerchantKey(cand.merchant, "") : "";
                boolean merchantMatch = !cleanMerchantKey.isEmpty() && !candKey.isEmpty()
                        && (candKey.equals(cleanMerchantKey)
                        || candKey.contains(cleanMerchantKey)
                        || cleanMerchantKey.contains(candKey));
                boolean redPacketMatch = redPacketHint
                        && ("发红包".equals(cand.category)
                        || (cand.merchant != null && cand.merchant.contains("红包"))
                        || (cand.rawText != null && cand.rawText.contains("红包")));
                if (!exactAmount && !merchantMatch && !redPacketMatch) continue;
                int score = exactAmount ? 100 : 50;
                if (merchantMatch) score += 80;
                if (redPacketMatch) score += 70;
                if (accountName != null && !accountName.isEmpty() && accountName.equals(cand.accountName)) {
                    score += 40;
                }
                if (score > bestScore) {
                    bestScore = score;
                    best = cand;
                }
            }
        }
        return bestScore >= 100 ? best : null;
    }

    boolean hasRecentRefundDuplicate(long amountCents, String accountName, long occurredAt) {
        if (amountCents <= 0) return false;
        long center = occurredAt > 0 ? occurredAt : System.currentTimeMillis();
        long start = center - 48L * 3600L * 1000L;
        long end = center + 300_000L;
        try (Cursor c = getReadableDatabase().query(
                "transactions", new String[]{"id"},
                "type='refund' AND amount_cents=? AND account_name=? AND occurred_at>=? AND occurred_at<=? AND confirm_status<>2",
                new String[]{String.valueOf(amountCents), accountName == null ? "" : accountName,
                        String.valueOf(start), String.valueOf(end)},
                null, null, "occurred_at DESC", "1")) {
            return c.moveToFirst();
        }
    }

    Transaction findAndEnrichRecentTransferTo(String toAccount, long amountCents, long occurredAt, String extraRaw) {
        if (toAccount == null || toAccount.isEmpty() || amountCents <= 0) return null;
        long center = occurredAt > 0 ? occurredAt : System.currentTimeMillis();
        try (Cursor cursor = getReadableDatabase().query(
                "transactions", null,
                "type='transfer' AND target_account=? AND amount_cents=? AND occurred_at>=? AND occurred_at<=? AND confirm_status<>2",
                new String[]{
                        toAccount, String.valueOf(amountCents),
                        String.valueOf(center - 300000L), String.valueOf(center + 300000L)
                },
                null, null, "occurred_at DESC", "1")) {
            if (cursor.moveToFirst()) {
                Transaction existing = fromCursor(cursor);
                existing.note = appendText(existing.note, extraRaw);
                existing.rawText = appendText(existing.rawText, extraRaw);
                existing.updatedAt = System.currentTimeMillis();
                update(existing);
                return existing;
            }
        }
        return null;
    }

    List<Transaction> findRecentTransfers(String accountName, boolean asSource, long amountCents, long occurredAt) {
        ArrayList<Transaction> results = new ArrayList<>();
        if (accountName == null || accountName.isEmpty() || amountCents <= 0) return results;
        long center = occurredAt > 0 ? occurredAt : System.currentTimeMillis();
        String col = asSource ? "account_name" : "target_account";
        try (Cursor cursor = getReadableDatabase().query(
                "transactions", null,
                "type='transfer' AND " + col + "=? AND amount_cents=? AND occurred_at>=? AND occurred_at<=? AND confirm_status<>2",
                new String[]{
                        accountName, String.valueOf(amountCents),
                        String.valueOf(center - 300000L), String.valueOf(center + 300000L)
                },
                null, null, "occurred_at DESC", "8")) {
            while (cursor.moveToNext()) {
                results.add(fromCursor(cursor));
            }
        }
        return results;
    }

    void enrichTransferRawText(long txId, String extraRaw) {
        if (txId <= 0 || extraRaw == null || extraRaw.trim().isEmpty()) return;
        Transaction existing = transactionById(txId);
        if (existing == null || !"transfer".equals(existing.type)) return;
        existing.note = appendText(existing.note, extraRaw);
        existing.rawText = appendText(existing.rawText, extraRaw);
        existing.updatedAt = System.currentTimeMillis();
        update(existing);
    }

    boolean hasRecentSameAmountExpense(long excludeId, String accountName, long amountCents, long occurredAt, long windowMs) {
        if (amountCents <= 0 || accountName == null || accountName.isEmpty()) return false;
        long center = occurredAt > 0 ? occurredAt : System.currentTimeMillis();
        long win = windowMs > 0 ? windowMs : 300000L;
        try (Cursor cursor = getReadableDatabase().query(
                "transactions", new String[]{"id"},
                "id<>? AND type='expense' AND account_name=? AND amount_cents=? AND occurred_at>=? AND occurred_at<=? AND confirm_status<>2",
                new String[]{
                        String.valueOf(excludeId), accountName, String.valueOf(amountCents),
                        String.valueOf(center - win), String.valueOf(center + win)
                },
                null, null, "occurred_at DESC", "1")) {
            return cursor.moveToFirst();
        }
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
        return search(query, null, limit);
    }

    List<Transaction> search(String query, String typeFilter, int limit) {
        String value = query == null ? "" : query.trim();
        String cleanType = (typeFilter == null || typeFilter.trim().isEmpty() || "all".equals(typeFilter.trim()))
                ? "" : typeFilter.trim();
        if (value.length() == 0 && cleanType.isEmpty()) {
            return recent(limit);
        }
        ArrayList<Transaction> results = new ArrayList<>();
        ArrayList<String> argList = new ArrayList<>();
        StringBuilder where = new StringBuilder("confirm_status<>2");
        if (!cleanType.isEmpty()) {
            where.append(" AND type=?");
            argList.add(cleanType);
        }
        if (value.length() > 0) {
            String like = "%" + value + "%";
            Long exactCents = parseQueryAmountCents(value);
            where.append(" AND (category LIKE ? OR merchant LIKE ? OR note LIKE ? OR account_name LIKE ? OR target_account LIKE ? OR tags LIKE ? OR confirm_tag LIKE ? OR source_app LIKE ? OR CAST(amount_cents AS TEXT) LIKE ?");
            for (int i = 0; i < 9; i++) argList.add(like);
            if (exactCents != null) {
                where.append(" OR amount_cents=?");
                argList.add(String.valueOf(exactCents));
            }
            where.append(")");
        }
        try (Cursor cursor = getReadableDatabase().query(
                "transactions", null, where.toString(), argList.toArray(new String[0]),
                null, null, "occurred_at DESC", String.valueOf(limit))) {
            while (cursor.moveToNext()) {
                results.add(fromCursor(cursor));
            }
        }
        return results;
    }

    private static Long parseQueryAmountCents(String raw) {
        if (raw == null) return null;
        String cleaned = raw.trim().replace("¥", "").replace("￥", "").replace(",", "").trim();
        if (cleaned.length() == 0 || !cleaned.matches("\\d+(?:\\.\\d{1,2})?")) {
            return null;
        }
        return parseYuanToCents(cleaned);
    }

    static Long parseYuanToCents(String raw) {
        if (raw == null) return null;
        String cleaned = raw.trim();
        if (cleaned.length() == 0) return null;
        try {
            java.math.BigDecimal bd = new java.math.BigDecimal(cleaned);
            if (bd.scale() > 2) {
                return null;
            }
            java.math.BigDecimal cents = bd.movePointRight(2);
            long val = cents.longValueExact();
            if (Math.abs(val) > 100_000_000_000L) {
                return null;
            }
            return val;
        } catch (RuntimeException ignored) {
            return null;
        }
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

    List<String> cashAccountNames(boolean includeUnconfirmed) {
        ArrayList<String> names = new ArrayList<>();
        if (includeUnconfirmed) {
            names.add("未确认账户");
        }
        for (Account account : accounts()) {
            if (!isDerivedInvestmentAccount(account.name)) {
                names.add(account.name);
            }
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

    /**
     * 净支出统计：所有支出扣除同周期退款（按同分类冲减支出语义，保证 结余 = 收入 - 净支出 与账户实际增减一致）。
     */
    long netExpenseBetween(long startMillis, long endMillis) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT COALESCE(SUM(CASE WHEN type='expense' THEN amount_cents WHEN type='refund' THEN -amount_cents ELSE 0 END), 0) "
                        + "FROM transactions WHERE type IN ('expense','refund') AND occurred_at>=? AND occurred_at<? AND confirm_status<>2",
                new String[]{String.valueOf(startMillis), String.valueOf(endMillis)})) {
            if (cursor.moveToFirst()) {
                return cursor.getLong(0);
            }
        }
        return 0;
    }

    long refundSumBetween(long startMillis, long endMillis) {
        return sumBetween("refund", startMillis, endMillis);
    }

    long categoryExpenseBetween(String category, long startMillis, long endMillis) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT COALESCE(SUM(CASE WHEN type='expense' THEN amount_cents WHEN type='refund' THEN -amount_cents ELSE 0 END), 0) "
                        + "FROM transactions WHERE type IN ('expense','refund') AND category=? AND occurred_at>=? AND occurred_at<? AND confirm_status<>2",
                new String[]{category, String.valueOf(startMillis), String.valueOf(endMillis)})) {
            if (cursor.moveToFirst()) {
                return cursor.getLong(0);
            }
        }
        return 0;
    }

    Map<String, Long> expenseByCategoryBetween(long startMillis, long endMillis) {
        Map<String, Long> results = new LinkedHashMap<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT CASE WHEN category IS NULL OR TRIM(category)='' THEN '其它' ELSE TRIM(category) END AS cat, "
                        + "COALESCE(SUM(CASE WHEN type='expense' THEN amount_cents WHEN type='refund' THEN -amount_cents ELSE 0 END), 0) AS total "
                        + "FROM transactions "
                        + "WHERE type IN ('expense','refund') AND occurred_at>=? AND occurred_at<? AND confirm_status<>2 "
                        + "GROUP BY cat HAVING total <> 0 ORDER BY total DESC",
                new String[]{String.valueOf(startMillis), String.valueOf(endMillis)})) {
            while (cursor.moveToNext()) {
                results.put(cursor.getString(0), cursor.getLong(1));
            }
        }
        return results;
    }

    List<Budget> activeMonthlyBudgets(long nowMillis) {
        long now = nowMillis > 0 ? nowMillis : System.currentTimeMillis();
        Map<String, Budget> byCategory = new LinkedHashMap<>();
        List<Budget> all = budgets();
        // 先选当月生效的预算
        for (Budget b : all) {
            if (!"month".equals(b.period)) continue;
            String key = (b.category == null || b.category.trim().isEmpty()) ? TOTAL_BUDGET_CATEGORY : b.category.trim();
            if (b.startAt <= now && b.endAt > now && !byCategory.containsKey(key)) {
                b.category = key;
                byCategory.put(key, b);
            }
        }
        // 跨月自动沿用最近一次设置的月度预算
        for (Budget b : all) {
            if (!"month".equals(b.period)) continue;
            String key = (b.category == null || b.category.trim().isEmpty()) ? TOTAL_BUDGET_CATEGORY : b.category.trim();
            if (!byCategory.containsKey(key)) {
                b.category = key;
                byCategory.put(key, b);
            }
        }
        ArrayList<Budget> ordered = new ArrayList<>();
        if (byCategory.containsKey(TOTAL_BUDGET_CATEGORY)) {
            ordered.add(byCategory.remove(TOTAL_BUDGET_CATEGORY));
        }
        ordered.addAll(byCategory.values());
        return ordered;
    }

    boolean deleteMonthlyBudget(String category) {
        String clean = (category == null || category.trim().isEmpty()) ? TOTAL_BUDGET_CATEGORY : category.trim();
        if (TOTAL_BUDGET_CATEGORY.equals(clean)) {
            return getWritableDatabase().delete("budgets",
                    "period='month' AND (category IS NULL OR category='' OR category=?)",
                    new String[]{TOTAL_BUDGET_CATEGORY}) > 0;
        }
        return getWritableDatabase().delete("budgets",
                "period='month' AND category=?", new String[]{clean}) > 0;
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

    InvestmentHolding yuebaoHolding() {
        List<InvestmentHolding> list = queryInvestments(getReadableDatabase(), "yuebao");
        return list.isEmpty() ? null : list.get(0);
    }

    long accountBalanceCents(String accountName) {
        if (accountName == null || accountName.trim().isEmpty()) {
            return 0L;
        }
        return accountBalance(getReadableDatabase(), accountName.trim());
    }

    long totalYuebaoAutoYieldCents() {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT COALESCE(SUM(amount_cents), 0) FROM transactions "
                        + "WHERE type='income' AND confirm_status<>2 AND notification_key LIKE 'yuebao:yield:%'",
                null)) {
            if (cursor.moveToFirst()) {
                return cursor.getLong(0);
            }
        }
        return 0L;
    }

    /**
     * 按余额宝货币基金每日「每万份收益」原子结算收益并同步增加「支付宝余额」：
     * - 首次无基准日期（price_date 为空）时仅对齐最新日期，不追溯补发历史收益，防止重复加账；
     * - 后续每发布新一日的万份收益（FSRQ > price_date），按当时支付宝余额逐日复利结算；
     * - 每笔收益使用确定性 notification_key（yuebao:yield:<code>:<date>），多次刷新严格幂等。
     */
    YuebaoSyncResult applyYuebaoYieldEntries(long holdingId, String expectedCode,
                                             List<InvestmentQuoteClient.MoneyFundDay> days,
                                             boolean creditAccount, long updatedAt) {
        if (holdingId <= 0 || days == null || days.isEmpty()) {
            return new YuebaoSyncResult(false, 0, 0L, false, "", 0L);
        }
        long now = updatedAt > 0 ? updatedAt : System.currentTimeMillis();
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            InvestmentHolding holding = investmentById(db, holdingId);
            if (holding == null || !"yuebao".equals(holding.assetType)) {
                return new YuebaoSyncResult(false, 0, 0L, false, "", 0L);
            }
            if (expectedCode != null && !expectedCode.trim().isEmpty()
                    && !expectedCode.trim().equals(holding.code)) {
                return new YuebaoSyncResult(false, 0, 0L, false, "", 0L);
            }
            ensureAssetAccountExists(db, ALIPAY_BALANCE_ACCOUNT, 6);
            long balanceCents = accountBalance(db, ALIPAY_BALANCE_ACCOUNT);
            InvestmentQuoteClient.MoneyFundDay latest = days.get(days.size() - 1);
            String lastAppliedDate = holding.priceDate == null ? "" : holding.priceDate.trim();

            if (lastAppliedDate.isEmpty()) {
                ContentValues hv = new ContentValues();
                hv.put("last_price", latest.tenThousandYield);
                hv.put("daily_change_pct", latest.sevenDayAnnualizedPct);
                hv.put("price_date", latest.priceDate);
                hv.put("quantity", Math.max(0L, balanceCents) / 100.0);
                hv.put("updated_at", now);
                db.update("investment_holdings", hv, "id=?", new String[]{String.valueOf(holdingId)});
                db.setTransactionSuccessful();
                return new YuebaoSyncResult(true, 0, 0L, true, latest.priceDate, 0L);
            }

            List<InvestmentQuoteClient.MoneyFundDay> pendingDays = new ArrayList<>();
            for (InvestmentQuoteClient.MoneyFundDay day : days) {
                if (day == null || day.priceDate == null || day.priceDate.isEmpty()) continue;
                if (day.priceDate.compareTo(lastAppliedDate) > 0) {
                    pendingDays.add(day);
                }
            }
            if (pendingDays.size() > 14) {
                pendingDays = pendingDays.subList(pendingDays.size() - 14, pendingDays.size());
            }

            long totalAddedCents = 0L;
            int settledDays = 0;
            long lastTxId = 0L;
            String newPriceDate = lastAppliedDate;

            for (InvestmentQuoteClient.MoneyFundDay day : pendingDays) {
                if (creditAccount && day.tenThousandYield > 0) {
                    long dayPrincipalCents = historicalAccountBalanceAtEndOfDay(
                            db, ALIPAY_BALANCE_ACCOUNT, day.priceDate, now, balanceCents);
                    long yieldCents = dayPrincipalCents > 0
                            ? Math.round((dayPrincipalCents / 10000.0) * day.tenThousandYield)
                            : 0L;
                    if (yieldCents > 0) {
                        String key = "yuebao:yield:" + holding.code + ":" + day.priceDate;
                        Transaction tx = new Transaction();
                        tx.type = "income";
                        tx.amountCents = yieldCents;
                        tx.sourceApp = "余额宝";
                        tx.accountName = ALIPAY_BALANCE_ACCOUNT;
                        tx.category = "股票基金";
                        tx.merchant = holding.name;
                        tx.confirmTag = "余额宝收益";
                        tx.tags = "余额宝收益";
                        tx.note = String.format(Locale.CHINA,
                                "余额宝每日收益自动刷新（%s · 万份收益 %.4f元 · 7日年化 %.4f%%）",
                                day.priceDate, day.tenThousandYield, day.sevenDayAnnualizedPct);
                        tx.rawText = tx.note;
                        tx.notificationKey = key;
                        tx.occurredAt = yuebaoYieldTimestamp(day.priceDate, now);
                        tx.createdAt = now;
                        tx.updatedAt = now;
                        tx.confirmStatus = Transaction.CONFIRM_CONFIRMED;
                        tx.confirmedAt = now;
                        normalizeTransaction(tx);
                        long inserted = db.insertWithOnConflict(
                                "transactions", null, transactionValues(tx), SQLiteDatabase.CONFLICT_IGNORE);
                        if (inserted > 0) {
                            applyTransactionToAccount(db, tx);
                            balanceCents += yieldCents;
                            totalAddedCents += yieldCents;
                            settledDays++;
                            lastTxId = inserted;
                        }
                    }
                }
                if (day.priceDate.compareTo(newPriceDate) > 0) {
                    newPriceDate = day.priceDate;
                }
            }

            ContentValues hv = new ContentValues();
            hv.put("last_price", latest.tenThousandYield);
            hv.put("daily_change_pct", latest.sevenDayAnnualizedPct);
            hv.put("price_date", newPriceDate);
            hv.put("quantity", Math.max(0L, balanceCents) / 100.0);
            hv.put("updated_at", now);
            db.update("investment_holdings", hv, "id=?", new String[]{String.valueOf(holdingId)});
            db.setTransactionSuccessful();
            return new YuebaoSyncResult(true, settledDays, totalAddedCents, false, newPriceDate, lastTxId);
        } finally {
            db.endTransaction();
        }
    }

    /**
     * 通过倒推该收益日之后发生的账单变动，还原指定日期日终时「支付宝余额」的真实计息本金，
     * 避免补算多日收益时因次日大额转入/消费/平账导致往日收益失真。
     */
    private long historicalAccountBalanceAtEndOfDay(SQLiteDatabase db, String accountName,
                                                    String yyyyMmDd, long now, long currentBalanceCents) {
        long cutoffMs = yuebaoEndOfDayTimestamp(yyyyMmDd);
        if (cutoffMs <= 0 || cutoffMs >= now) {
            return Math.max(0L, currentBalanceCents);
        }
        long laterDeltaCents = 0L;
        try (Cursor cursor = db.query(
                "transactions",
                new String[]{"type", "amount_cents", "account_name", "target_account", "merchant", "note"},
                "confirm_status<>2 AND occurred_at>? AND (account_name=? OR target_account=? OR (type='transfer' AND (target_account IS NULL OR target_account='') AND merchant=?))",
                new String[]{String.valueOf(cutoffMs), accountName, accountName, accountName},
                null, null, null)) {
            while (cursor.moveToNext()) {
                String type = cursor.getString(0);
                long amount = cursor.getLong(1);
                String acc = cursor.getString(2);
                String target = cursor.getString(3);
                String merchant = cursor.getString(4);
                String note = cursor.getString(5);
                if ("income".equals(type) || "refund".equals(type)) {
                    if (accountName.equals(acc)) {
                        laterDeltaCents += amount;
                    }
                } else if ("expense".equals(type)) {
                    if (accountName.equals(acc)) {
                        laterDeltaCents -= amount;
                    }
                } else if ("transfer".equals(type)) {
                    String toAcc = (target != null && !target.isEmpty()) ? target : merchant;
                    if (accountName.equals(acc) && !accountName.equals(toAcc)) {
                        laterDeltaCents -= amount;
                    }
                    if (accountName.equals(toAcc) && !accountName.equals(acc)) {
                        laterDeltaCents += amount;
                    }
                } else if ("adjustment".equals(type) && accountName.equals(acc)) {
                    laterDeltaCents += parseAdjustmentSignedDelta(note);
                }
            }
        }
        return Math.max(0L, currentBalanceCents - laterDeltaCents);
    }

    static long parseAdjustmentSignedDelta(String note) {
        if (note == null || note.isEmpty()) return 0L;
        int arrow = note.indexOf("->");
        if (arrow <= 0) return 0L;
        String left = note.substring(0, arrow).replace("平账：", "").replace("平账:", "").trim();
        String right = note.substring(arrow + 2).trim();
        Long oldCents = parseSignedYuanToCents(left);
        Long newCents = parseSignedYuanToCents(right);
        if (oldCents == null || newCents == null) return 0L;
        return newCents - oldCents;
    }

    private static Long parseSignedYuanToCents(String raw) {
        if (raw == null) return null;
        String s = raw.trim().replace(",", "");
        if (s.isEmpty()) return null;
        boolean neg = s.startsWith("-");
        if (neg || s.startsWith("+")) s = s.substring(1).trim();
        Long abs = parseYuanToCents(s);
        if (abs == null) return null;
        return neg ? -abs : abs;
    }

    private static long yuebaoEndOfDayTimestamp(String yyyyMmDd) {
        if (yyyyMmDd != null && yyyyMmDd.matches("\\d{4}-\\d{2}-\\d{2}")) {
            try {
                Calendar cal = Calendar.getInstance();
                cal.set(Calendar.YEAR, Integer.parseInt(yyyyMmDd.substring(0, 4)));
                cal.set(Calendar.MONTH, Integer.parseInt(yyyyMmDd.substring(5, 7)) - 1);
                cal.set(Calendar.DAY_OF_MONTH, Integer.parseInt(yyyyMmDd.substring(8, 10)));
                cal.set(Calendar.HOUR_OF_DAY, 23);
                cal.set(Calendar.MINUTE, 59);
                cal.set(Calendar.SECOND, 59);
                cal.set(Calendar.MILLISECOND, 999);
                return cal.getTimeInMillis();
            } catch (RuntimeException ignored) {
            }
        }
        return 0L;
    }

    private static long yuebaoYieldTimestamp(String yyyyMmDd, long fallbackNow) {
        if (yyyyMmDd != null && yyyyMmDd.matches("\\d{4}-\\d{2}-\\d{2}")) {
            try {
                Calendar cal = Calendar.getInstance();
                cal.set(Calendar.YEAR, Integer.parseInt(yyyyMmDd.substring(0, 4)));
                cal.set(Calendar.MONTH, Integer.parseInt(yyyyMmDd.substring(5, 7)) - 1);
                cal.set(Calendar.DAY_OF_MONTH, Integer.parseInt(yyyyMmDd.substring(8, 10)));
                cal.set(Calendar.HOUR_OF_DAY, 21);
                cal.set(Calendar.MINUTE, 0);
                cal.set(Calendar.SECOND, 0);
                cal.set(Calendar.MILLISECOND, 0);
                return Math.min(cal.getTimeInMillis(), fallbackNow);
            } catch (RuntimeException ignored) {
            }
        }
        return fallbackNow;
    }

    long upsertInvestment(InvestmentHolding holding) {
        if (holding == null) {
            return -1;
        }
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long id = holding.id;
            InvestmentHolding oldHolding = id > 0 ? investmentById(db, id) : null;
            if (id <= 0) {
                ContentValues values = investmentValues(holding);
                id = db.insert("investment_holdings", null, values);
                if (id == -1) {
                    return -1;
                }
                holding.id = id;
            } else {
                if (oldHolding == null) {
                    return -1;
                }
                ContentValues values = new ContentValues();
                String newCode = holding.code == null ? "" : holding.code.trim();
                values.put("asset_type", holding.assetType == null ? "" : holding.assetType.trim());
                values.put("code", newCode);
                values.put("name", holding.name == null ? "" : holding.name.trim());
                values.put("quantity", holding.quantity);
                values.put("avg_cost", holding.avgCost);
                values.put("fee_rate", holding.feeRate);
                values.put("updated_at", System.currentTimeMillis());
                // 仅在代码变更时重置行情日期，不覆盖后台刚拉取的最新报价
                if (!newCode.equals(oldHolding.code)) {
                    values.put("price_date", "");
                    values.put("daily_change_pct", 0.0);
                    if ("yuebao".equals(normalizeInvestmentType(holding.assetType))) {
                        values.put("last_price", 0.0);
                    } else if (holding.avgCost > 0) {
                        values.put("last_price", holding.avgCost);
                    }
                }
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
            try (Cursor c = db.query("gold_trades", new String[]{"tx_id"}, "holding_id=?",
                    new String[]{String.valueOf(id)}, null, null, null)) {
                while (c.moveToNext()) {
                    long sellTxId = c.getLong(0);
                    db.delete("transactions", "notification_key=?",
                            new String[]{GOLD_PROFIT_KEY_PREFIX + sellTxId});
                }
            }
            db.delete("gold_lots", "holding_id=?", new String[]{String.valueOf(id)});
            db.delete("gold_trades", "holding_id=?", new String[]{String.valueOf(id)});
            db.delete("investment_holdings", "id=?", new String[]{String.valueOf(id)});
            syncInvestmentAccountBalances(db);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    boolean updateInvestmentQuote(long id, double lastPrice, double dailyChangePct, String priceDate, long updatedAt) {
        return updateInvestmentQuote(id, null, lastPrice, dailyChangePct, priceDate, updatedAt);
    }

    boolean updateInvestmentQuote(long id, String expectedCode, double lastPrice, double dailyChangePct, String priceDate, long updatedAt) {
        if (id <= 0) {
            return false;
        }
        SQLiteDatabase db = getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put("last_price", lastPrice);
        values.put("daily_change_pct", dailyChangePct);
        values.put("price_date", priceDate == null ? "" : priceDate);
        values.put("updated_at", updatedAt);
        db.beginTransaction();
        try {
            int rows;
            if (expectedCode != null && expectedCode.trim().length() > 0) {
                rows = db.update("investment_holdings", values, "id=? AND code=?",
                        new String[]{String.valueOf(id), expectedCode.trim()});
            } else {
                rows = db.update("investment_holdings", values, "id=?", new String[]{String.valueOf(id)});
            }
            if (rows > 0) {
                syncInvestmentAccountBalances(db);
            }
            db.setTransactionSuccessful();
            return rows > 0;
        } finally {
            db.endTransaction();
        }
    }

    boolean recordGoldTrade(long id, boolean isBuy, double grams, double unitPrice) {
        return recordGoldTrade(id, isBuy, grams, unitPrice, true, -1.0);
    }

    /**
     * 记录黄金买卖：
     * - 买入：从「浙商银行」扣款，流入「黄金交易池」并按加权法重算均价。
     * - 卖出/赎回：从「黄金交易池」扣减克重，实际到账金额（已扣赎回手续费）回款至「浙商银行」。
     * @return true 成功；false 持仓不存在或超卖被拒绝
     */
    boolean recordGoldTrade(long id, boolean isBuy, double grams, double unitPrice,
                            boolean syncZheshangBank, double actualBankAmountYuan) {
        return recordGoldTrade(id, isBuy, grams, unitPrice, syncZheshangBank, actualBankAmountYuan, 0L);
    }

    boolean recordGoldTrade(long id, boolean isBuy, double grams, double unitPrice,
                            boolean syncZheshangBank, double actualBankAmountYuan, long preferredLotId) {
        if (id <= 0 || grams <= 0 || unitPrice < 0) {
            return false;
        }
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            InvestmentHolding holding = investmentById(db, id);
            if (holding == null) {
                return false;
            }
            if (!isBuy && grams > holding.quantity + 0.0001) {
                return false;
            }
            double newQuantity;
            double newAvgCost;
            long zheshangDeltaCents = 0L;
            long now = System.currentTimeMillis();
            if ("gold".equals(holding.assetType)) {
                boolean[] ok = new boolean[]{true};
                List<GoldLot> openLots = computeOpenGoldLots(db, id, ok);
                if (!ok[0]) {
                    return false;
                }
                if (isBuy) {
                    openLots.add(new GoldLot(grams, unitPrice, now, "手动买入"));
                    zheshangDeltaCents = -Math.round(grams * unitPrice * 100.0);
                } else {
                    GoldDeductionResult ded = deductGoldLots(openLots, grams, preferredLotId);
                    if (!ded.ok) {
                        return false;
                    }
                    long sellCents = actualBankAmountYuan > 0
                            ? Math.round(actualBankAmountYuan * 100.0)
                            : Math.round(grams * unitPrice * 100.0);
                    zheshangDeltaCents = sellCents;
                    long realizedProfitCents = sellCents - ded.matchedCostCents;
                    if (realizedProfitCents != 0L) {
                        insertManualGoldProfitTransaction(db, holding, grams, sellCents,
                                ded.matchedCostCents, realizedProfitCents, ded.matchedDesc, now);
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
                    newQuantity = Math.max(0, holding.quantity - grams);
                    newAvgCost = newQuantity > 0 ? holding.avgCost : 0;
                    if (actualBankAmountYuan > 0) {
                        zheshangDeltaCents = Math.round(actualBankAmountYuan * 100.0);
                    } else {
                        zheshangDeltaCents = Math.round(grams * unitPrice * 100.0);
                    }
                }
                ContentValues values = new ContentValues();
                values.put("quantity", newQuantity);
                values.put("avg_cost", newAvgCost);
                values.put("updated_at", now);
                db.update("investment_holdings", values, "id=?", new String[]{String.valueOf(id)});
            }

            if (syncZheshangBank && zheshangDeltaCents != 0L) {
                ensureAssetAccountExists(db, ZHESHANG_BANK_ACCOUNT, 18);
                db.execSQL("UPDATE accounts SET balance_cents = balance_cents + ? WHERE name = ?",
                        new Object[]{zheshangDeltaCents, ZHESHANG_BANK_ACCOUNT});
            }
            syncInvestmentAccountBalances(db);
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    GoldTradeResult applyGoldTradeTransaction(String bankAccount, boolean isBuy, long amountCents,
                                              double explicitGrams, String sourceApp, String rawText,
                                              String notificationKey, long occurredAt, String dedupeKey) {
        return applyGoldTradeTransaction(0L, bankAccount, isBuy, amountCents, explicitGrams,
                sourceApp, rawText, notificationKey, occurredAt, dedupeKey, false, 0L);
    }

    GoldTradeResult applyGoldTradeTransaction(long targetHoldingId, String bankAccount, boolean isBuy, long amountCents,
                                              double explicitGrams, String sourceApp, String rawText,
                                              String notificationKey, long occurredAt, String dedupeKey) {
        return applyGoldTradeTransaction(targetHoldingId, bankAccount, isBuy, amountCents, explicitGrams,
                sourceApp, rawText, notificationKey, occurredAt, dedupeKey, false, 0L);
    }

    /**
     * 原子黄金交易入口（单事务提交：防重检查 -> 写转账账单 -> 更新银行余额 -> 写 gold_trades -> 按序重放持仓并计算平仓收益 -> 同步交易池市值）。
     * - 买金仅作为「银行卡 → 黄金交易池」资产转移（不计入支出）；
     * - 卖金匹配买入单笔核算成本与利润，将实际平仓盈亏同步计入「黄金收益」收入。
     */
    GoldTradeResult applyGoldTradeTransaction(long targetHoldingId, String bankAccount, boolean isBuy, long amountCents,
                                              double explicitGrams, String sourceApp, String rawText,
                                              String notificationKey, long occurredAt, String dedupeKey,
                                              boolean strictImplicitGold, long preferredLotId) {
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
                ? uniqueKey("gold:" + direction + ":" + amountCents + ":" + (cleanRaw.hashCode() & 0x7fffffff))
                : dedupeKey.trim();

        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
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

            long existingTxId = findDuplicateGoldTradeTxId(db, cleanDedupe, notificationKey, effectiveSource,
                    direction, amountCents, eventTime, gold.id, explicitGrams);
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

            ensureGoldBaseline(db, gold);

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
                if (strictImplicitGold) {
                    // 无黄金关键词的浙商银行隐式推算收紧容差，避免误劫持普通大额收支
                    double tol = Math.max(0.06, rounded * 0.03);
                    if (rounded < 1 || Math.abs(rawGrams - rounded) > tol) {
                        return GoldTradeResult.error("金额与整克金价偏差过大，请手动确认");
                    }
                    grams = (double) rounded;
                } else {
                    if (rounded >= 1 && Math.abs(rawGrams - rounded) <= 0.12) {
                        grams = (double) rounded;
                    } else if (rawGrams >= 0.01 && rawGrams <= 1000.0) {
                        grams = Math.round(rawGrams * 10000.0) / 10000.0;
                    } else {
                        return GoldTradeResult.error("金额与当前金价换算克重异常，请手动确认");
                    }
                }
            }

            if (!isBuy && grams > gold.quantity + 0.0001) {
                return GoldTradeResult.error("当前黄金持仓不足 " + formatGrams(grams) + "，请先核对持仓");
            }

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
                    ? uniqueKey("gold:" + direction + ":" + amountCents)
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

            ensureAssetAccountExists(db, bank, ZHESHANG_BANK_ACCOUNT.equals(bank) ? 18 : 25);
            long bankDelta = isBuy ? -amountCents : amountCents;
            db.execSQL("UPDATE accounts SET balance_cents = balance_cents + ? WHERE name = ?",
                    new Object[]{bankDelta, bank});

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
            gt.put("preferred_lot_id", Math.max(0L, preferredLotId));
            gt.put("created_at", now);
            long gtId = db.insertWithOnConflict("gold_trades", null, gt, SQLiteDatabase.CONFLICT_IGNORE);
            if (gtId <= 0) {
                return GoldTradeResult.error("黄金交易幂等键冲突，已回滚本次写入");
            }

            if (!replayGoldHolding(db, gold.id)) {
                return GoldTradeResult.error("持仓克重不足，已回滚本次交易");
            }

            long matchedCostCents = 0L;
            long realizedProfitCents = 0L;
            String matchedDesc = "";
            if (!isBuy) {
                try (Cursor c = db.query("gold_trades",
                        new String[]{"matched_cost_cents", "realized_profit_cents", "matched_lot_desc"},
                        "tx_id=?", new String[]{String.valueOf(txId)}, null, null, null, "1")) {
                    if (c.moveToFirst()) {
                        matchedCostCents = c.getLong(0);
                        realizedProfitCents = c.getLong(1);
                        matchedDesc = c.getString(2);
                    }
                }
            }
            db.setTransactionSuccessful();
            return GoldTradeResult.ok(txId, grams, matchedCostCents, realizedProfitCents, matchedDesc);
        } finally {
            db.endTransaction();
        }
    }

    /**
     * 将已有的普通银行支出/收入账单原子转换为买金/卖金交易（买金不计支出，卖金匹配持仓并统计收益入收入）。
     */
    GoldTradeResult convertTransactionToGoldTrade(long txId, boolean isBuy, double explicitGrams, long preferredLotId) {
        if (txId <= 0) {
            return GoldTradeResult.error("无效账单");
        }
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Transaction old = transactionById(db, txId);
            if (old == null || old.confirmStatus == Transaction.CONFIRM_IGNORED
                    || "transfer".equals(old.type) || "adjustment".equals(old.type)
                    || isGoldProfitTransaction(old) || old.amountCents <= 0) {
                return GoldTradeResult.error("该账单不支持转换为黄金交易");
            }
            String bank = (old.accountName != null && !old.accountName.trim().isEmpty()
                    && !"未确认账户".equals(old.accountName) && !isDerivedInvestmentAccount(old.accountName))
                    ? old.accountName.trim() : ZHESHANG_BANK_ACCOUNT;
            String raw = (old.rawText != null && !old.rawText.trim().isEmpty()) ? old.rawText : old.note;
            String source = (old.sourceApp != null && !old.sourceApp.trim().isEmpty()) ? old.sourceApp : bank;
            String oldKey = old.notificationKey;
            long occurredAt = old.occurredAt;
            long amountCents = old.amountCents;

            applyTransactionToAccount(db, old, -1);
            db.delete("transactions", "id=?", new String[]{String.valueOf(txId)});

            GoldTradeResult res = applyGoldTradeTransaction(0L, bank, isBuy, amountCents, explicitGrams,
                    source, raw, oldKey, occurredAt, "", false, preferredLotId);
            if (!res.success) {
                return res;
            }
            if (res.transactionId > 0 && res.transactionId != txId) {
                ContentValues logUpdate = new ContentValues();
                logUpdate.put("tx_id", res.transactionId);
                db.update("auto_record_logs", logUpdate, "tx_id=?", new String[]{String.valueOf(txId)});
            }
            db.setTransactionSuccessful();
            return res;
        } finally {
            db.endTransaction();
        }
    }

    GoldSellPreview previewGoldSell(long holdingId, double grams, long sellAmountCents, long preferredLotId) {
        GoldSellPreview preview = new GoldSellPreview();
        if (holdingId <= 0 || grams <= 0 || sellAmountCents <= 0) {
            preview.errorMessage = "请输入有效克重与回款金额";
            return preview;
        }
        boolean[] ok = new boolean[]{true};
        List<GoldLot> openLots = computeOpenGoldLots(getReadableDatabase(), holdingId, ok);
        if (!ok[0]) {
            preview.errorMessage = "当前持仓状态异常";
            return preview;
        }
        GoldDeductionResult ded = deductGoldLots(openLots, grams, preferredLotId);
        if (!ded.ok) {
            preview.errorMessage = "持仓克重不足 " + formatGrams(grams);
            return preview;
        }
        preview.ok = true;
        preview.matchedCostCents = ded.matchedCostCents;
        preview.realizedProfitCents = sellAmountCents - ded.matchedCostCents;
        preview.matchedLotDesc = ded.matchedDesc;
        return preview;
    }

    long totalGoldRealizedProfitCents(long holdingId) {
        long total = 0L;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT COALESCE(SUM(realized_profit_cents), 0) FROM gold_trades WHERE holding_id=? AND direction='sell'",
                new String[]{String.valueOf(holdingId)})) {
            if (c.moveToFirst()) total += c.getLong(0);
        }
        try (Cursor c = db.rawQuery(
                "SELECT COALESCE(SUM(amount_cents), 0) FROM transactions WHERE type='income' AND confirm_status<>2 AND notification_key LIKE ?",
                new String[]{GOLD_PROFIT_KEY_PREFIX + "manual:" + holdingId + ":%"})) {
            if (c.moveToFirst()) total += c.getLong(0);
        }
        return total;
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
                                            String sourceApp, String direction, long amountCents, long occurredAt,
                                            long holdingId, double explicitGrams) {
        boolean hasExplicitOrder = dedupeKey != null && dedupeKey.startsWith("order:");
        if (dedupeKey != null && dedupeKey.length() > 0) {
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
        // 3) 校验同一持仓且显式克重不冲突
        long windowStart = occurredAt - 600000L;
        long windowEnd = occurredAt + 600000L;
        String src = sourceApp == null ? "" : sourceApp;
        String srcToken = "%|" + src + "|%";
        String sql = hasExplicitOrder
                ? "holding_id=? AND direction=? AND amount_cents=? AND source_app<>? AND matched_sources NOT LIKE ? AND dedupe_key NOT LIKE 'order:%' AND occurred_at>=? AND occurred_at<=?"
                : "holding_id=? AND direction=? AND amount_cents=? AND source_app<>? AND matched_sources NOT LIKE ? AND occurred_at>=? AND occurred_at<=?";
        try (Cursor c = db.query("gold_trades", new String[]{"tx_id", "grams"}, sql,
                new String[]{String.valueOf(holdingId), direction, String.valueOf(amountCents), src, srcToken,
                        String.valueOf(windowStart), String.valueOf(windowEnd)},
                null, null, "occurred_at DESC", "5")) {
            while (c.moveToNext()) {
                double candidateGrams = c.getDouble(1);
                if (explicitGrams > 0 && candidateGrams > 0 && Math.abs(candidateGrams - explicitGrams) > 0.35) {
                    continue;
                }
                return c.getLong(0);
            }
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

    long latestGoldTradeId(long holdingId) {
        return maxGoldTradeId(getReadableDatabase(), holdingId);
    }

    List<GoldLot> openGoldLots(long holdingId) {
        if (holdingId <= 0) return new ArrayList<>();
        boolean[] ok = new boolean[]{true};
        return computeOpenGoldLots(getReadableDatabase(), holdingId, ok);
    }

    boolean saveGoldLots(long holdingId, List<GoldLot> lots) {
        return saveGoldLots(holdingId, lots, -1L);
    }

    boolean saveGoldLots(long holdingId, List<GoldLot> lots, long expectedMaxTradeId) {
        if (holdingId <= 0) return false;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (expectedMaxTradeId >= 0 && maxGoldTradeId(db, holdingId) != expectedMaxTradeId) {
                return false;
            }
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
            return true;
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

    static GoldDeductionResult deductGoldLots(List<GoldLot> openLots, double gramsToSell, long preferredLotId) {
        GoldDeductionResult res = new GoldDeductionResult();
        if (gramsToSell <= 0.000001) {
            res.ok = true;
            return res;
        }
        Collections.sort(openLots, new Comparator<GoldLot>() {
            @Override
            public int compare(GoldLot a, GoldLot b) {
                if (preferredLotId > 0) {
                    boolean aPref = a.id == preferredLotId;
                    boolean bPref = b.id == preferredLotId;
                    if (aPref != bPref) return aPref ? -1 : 1;
                }
                int c = Double.compare(a.unitPrice, b.unitPrice);
                if (c != 0) return c;
                c = Long.compare(a.boughtAt, b.boughtAt);
                if (c != 0) return c;
                return Long.compare(a.id, b.id);
            }
        });
        double remaining = gramsToSell;
        double matchedCostYuan = 0.0;
        StringBuilder desc = new StringBuilder();
        int descCount = 0;
        for (GoldLot lot : openLots) {
            if (remaining <= 0.000001) break;
            if (lot.grams <= 0.000001) continue;
            double take;
            if (lot.grams > remaining + 0.000001) {
                take = remaining;
                lot.grams -= remaining;
                remaining = 0.0;
            } else {
                take = lot.grams;
                remaining -= lot.grams;
                lot.grams = 0.0;
            }
            matchedCostYuan += take * lot.unitPrice;
            if (descCount < 3) {
                if (desc.length() > 0) desc.append(" + ");
                desc.append(formatGrams(take)).append("@").append(String.format(Locale.CHINA, "%.2f", lot.unitPrice));
            } else if (descCount == 3) {
                desc.append(" 等");
            }
            descCount++;
        }
        for (int i = openLots.size() - 1; i >= 0; i--) {
            if (openLots.get(i).grams <= 0.000001) {
                openLots.remove(i);
            }
        }
        res.ok = remaining <= 0.0001;
        res.matchedCostCents = Math.round(matchedCostYuan * 100.0);
        res.matchedDesc = desc.toString();
        return res;
    }

    private List<GoldLot> computeOpenGoldLots(SQLiteDatabase db, long holdingId, boolean[] okOut) {
        return computeOpenGoldLots(db, holdingId, okOut, false);
    }

    private List<GoldLot> computeOpenGoldLots(SQLiteDatabase db, long holdingId, boolean[] okOut, boolean syncRealizedProfits) {
        ArrayList<GoldLot> openLots = new ArrayList<>();
        if (okOut != null && okOut.length > 0) okOut[0] = true;
        if (holdingId <= 0) return openLots;

        InvestmentHolding holding = syncRealizedProfits ? investmentById(db, holdingId) : null;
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
                new String[]{"id", "tx_id", "direction", "grams", "amount_cents", "occurred_at", "preferred_lot_id"},
                "holding_id=? AND id>?", new String[]{String.valueOf(holdingId), String.valueOf(baseTradeId)},
                null, null, "occurred_at ASC, id ASC")) {
            while (c.moveToNext()) {
                long gtId = c.getLong(0);
                long txId = c.getLong(1);
                String dir = c.getString(2);
                double grams = c.getDouble(3);
                long amountCents = c.getLong(4);
                double yuan = amountCents / 100.0;
                long occurredAt = c.getLong(5);
                long prefLotId = c.getLong(6);
                if (grams <= 0.000001) continue;
                if ("buy".equals(dir)) {
                    GoldLot lot = new GoldLot(grams, yuan / grams, occurredAt, "买入");
                    lot.id = 1000000L + gtId;
                    lot.holdingId = holdingId;
                    openLots.add(lot);
                } else {
                    GoldDeductionResult ded = deductGoldLots(openLots, grams, prefLotId);
                    if (!ded.ok) {
                        if (okOut != null && okOut.length > 0) okOut[0] = false;
                        return new ArrayList<>();
                    }
                    if (syncRealizedProfits) {
                        long profitCents = amountCents - ded.matchedCostCents;
                        ContentValues pv = new ContentValues();
                        pv.put("matched_cost_cents", ded.matchedCostCents);
                        pv.put("realized_profit_cents", profitCents);
                        pv.put("matched_lot_desc", ded.matchedDesc);
                        db.update("gold_trades", pv, "id=?", new String[]{String.valueOf(gtId)});
                        syncGoldProfitTransaction(db, holding, txId, grams, amountCents,
                                ded.matchedCostCents, profitCents, ded.matchedDesc, occurredAt);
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

    private void syncGoldProfitTransaction(SQLiteDatabase db, InvestmentHolding holding, long sellTxId,
                                           double grams, long sellAmountCents, long matchedCostCents,
                                           long realizedProfitCents, String matchedDesc, long occurredAt) {
        if (sellTxId <= 0) return;
        String key = GOLD_PROFIT_KEY_PREFIX + sellTxId;
        if (realizedProfitCents == 0L) {
            db.delete("transactions", "notification_key=?", new String[]{key});
            return;
        }
        long now = System.currentTimeMillis();
        long eventTime = occurredAt > 0 ? occurredAt : now;
        String tag = realizedProfitCents >= 0 ? "卖金收益" : "卖金亏损";
        String goldName = (holding != null && holding.name != null && !holding.name.isEmpty())
                ? holding.name : "浙商黄金";
        String detail = "卖金 " + formatGrams(grams) + " 平仓盈亏（回款 ¥"
                + PaymentParser.formatMoney(sellAmountCents) + " − 成本 ¥"
                + PaymentParser.formatMoney(matchedCostCents)
                + (matchedDesc == null || matchedDesc.isEmpty() ? "" : " · 匹配 " + matchedDesc) + "）";

        long existingId = txIdByNotificationKey(db, key);
        if (existingId > 0) {
            ContentValues v = new ContentValues();
            v.put("type", "income");
            v.put("amount_cents", realizedProfitCents);
            v.put("account_name", INVESTMENT_GOLD_ACCOUNT);
            v.put("category", GOLD_PROFIT_CATEGORY);
            v.put("confirm_tag", tag);
            v.put("tags", tag);
            v.put("merchant", goldName);
            v.put("note", detail);
            v.put("occurred_at", eventTime);
            v.put("confirm_status", Transaction.CONFIRM_CONFIRMED);
            v.put("updated_at", now);
            db.update("transactions", v, "id=?", new String[]{String.valueOf(existingId)});
        } else {
            Transaction profitTx = new Transaction();
            profitTx.type = "income";
            profitTx.amountCents = realizedProfitCents;
            profitTx.sourceApp = INVESTMENT_GOLD_ACCOUNT;
            profitTx.accountName = INVESTMENT_GOLD_ACCOUNT;
            profitTx.targetAccountName = "";
            profitTx.category = GOLD_PROFIT_CATEGORY;
            profitTx.confirmTag = tag;
            profitTx.tags = tag;
            profitTx.merchant = goldName;
            profitTx.note = detail;
            profitTx.rawText = detail;
            profitTx.notificationKey = key;
            profitTx.occurredAt = eventTime;
            profitTx.createdAt = now;
            profitTx.updatedAt = now;
            profitTx.confirmStatus = Transaction.CONFIRM_CONFIRMED;
            profitTx.confirmedAt = now;
            normalizeTransaction(profitTx);
            db.insertWithOnConflict("transactions", null, transactionValues(profitTx), SQLiteDatabase.CONFLICT_REPLACE);
        }
    }

    private void insertManualGoldProfitTransaction(SQLiteDatabase db, InvestmentHolding holding,
                                                   double grams, long sellAmountCents, long matchedCostCents,
                                                   long realizedProfitCents, String matchedDesc, long occurredAt) {
        if (holding == null || realizedProfitCents == 0L) return;
        long now = System.currentTimeMillis();
        long eventTime = occurredAt > 0 ? occurredAt : now;
        String tag = realizedProfitCents >= 0 ? "卖金收益" : "卖金亏损";
        String detail = "手动卖金 " + formatGrams(grams) + " 平仓盈亏（回款 ¥"
                + PaymentParser.formatMoney(sellAmountCents) + " − 成本 ¥"
                + PaymentParser.formatMoney(matchedCostCents)
                + (matchedDesc == null || matchedDesc.isEmpty() ? "" : " · 匹配 " + matchedDesc) + "）";
        Transaction profitTx = new Transaction();
        profitTx.type = "income";
        profitTx.amountCents = realizedProfitCents;
        profitTx.sourceApp = INVESTMENT_GOLD_ACCOUNT;
        profitTx.accountName = INVESTMENT_GOLD_ACCOUNT;
        profitTx.targetAccountName = "";
        profitTx.category = GOLD_PROFIT_CATEGORY;
        profitTx.confirmTag = tag;
        profitTx.tags = tag;
        profitTx.merchant = holding.name == null || holding.name.isEmpty() ? "浙商黄金" : holding.name;
        profitTx.note = detail;
        profitTx.rawText = detail;
        profitTx.notificationKey = uniqueKey(GOLD_PROFIT_KEY_PREFIX + "manual:" + holding.id);
        profitTx.occurredAt = eventTime;
        profitTx.createdAt = now;
        profitTx.updatedAt = now;
        profitTx.confirmStatus = Transaction.CONFIRM_CONFIRMED;
        profitTx.confirmedAt = now;
        normalizeTransaction(profitTx);
        db.insertWithOnConflict("transactions", null, transactionValues(profitTx), SQLiteDatabase.CONFLICT_IGNORE);
    }

    private boolean replayGoldHolding(SQLiteDatabase db, long holdingId) {
        if (holdingId <= 0) return true;
        boolean[] ok = new boolean[]{true};
        List<GoldLot> openLots = computeOpenGoldLots(db, holdingId, ok, true);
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

    private boolean isPreRebaseGoldTrade(SQLiteDatabase db, long txId) {
        if (txId <= 0) return false;
        try (Cursor c = db.query("gold_trades", new String[]{"id", "holding_id"}, "tx_id=?",
                new String[]{String.valueOf(txId)}, null, null, null, "1")) {
            if (!c.moveToFirst()) return false;
            long gtId = c.getLong(0);
            long holdingId = c.getLong(1);
            return gtId <= holdingBaseTradeId(db, holdingId);
        }
    }

    boolean isPreRebaseGoldTrade(long txId) {
        return isPreRebaseGoldTrade(getReadableDatabase(), txId);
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
        db.updateWithOnConflict("gold_trades", v, "tx_id=? AND dedupe_key NOT LIKE 'order:%'",
                new String[]{String.valueOf(txId)}, SQLiteDatabase.CONFLICT_IGNORE);
    }

    private boolean reverseGoldTradeByTxId(SQLiteDatabase db, long txId, Transaction snapshotTarget) {
        if (txId <= 0) return true;
        long gtId = 0;
        long holdingId = 0;
        String direction = "";
        double grams = 0;
        double prevAvgCost = 0;
        String dedupeKey = "";
        String matchedSources = "";
        long preferredLotId = 0L;
        try (Cursor c = db.query("gold_trades",
                new String[]{"id", "holding_id", "direction", "grams", "prev_avg_cost", "dedupe_key", "matched_sources", "preferred_lot_id"},
                "tx_id=?", new String[]{String.valueOf(txId)}, null, null, null, "1")) {
            if (!c.moveToFirst()) return true;
            gtId = c.getLong(0);
            holdingId = c.getLong(1);
            direction = c.getString(2);
            grams = c.getDouble(3);
            prevAvgCost = c.getDouble(4);
            dedupeKey = c.getString(5);
            matchedSources = c.getString(6);
            preferredLotId = c.getLong(7);
        }
        db.delete("transactions", "notification_key=?", new String[]{GOLD_PROFIT_KEY_PREFIX + txId});
        InvestmentHolding holding = investmentById(db, holdingId);
        if (holding == null) {
            db.delete("gold_trades", "tx_id=?", new String[]{String.valueOf(txId)});
            syncInvestmentAccountBalances(db);
            return true;
        }
        long baseTradeId = holdingBaseTradeId(db, holdingId);
        if (snapshotTarget != null && gtId > baseTradeId) {
            snapshotTarget.goldTradeId = gtId;
            snapshotTarget.goldHoldingId = holdingId;
            snapshotTarget.goldDirection = direction;
            snapshotTarget.goldGrams = grams;
            snapshotTarget.goldPrevAvgCost = prevAvgCost;
            snapshotTarget.goldDedupeKey = dedupeKey == null ? "" : dedupeKey;
            snapshotTarget.goldMatchedSources = matchedSources == null ? "" : matchedSources;
            snapshotTarget.goldPreferredLotId = preferredLotId;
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
        if (tx.goldTradeId > 0) {
            gt.put("id", tx.goldTradeId);
        }
        gt.put("tx_id", tx.id);
        gt.put("holding_id", holding.id);
        gt.put("direction", tx.goldDirection);
        gt.put("grams", tx.goldGrams);
        gt.put("unit_price_cents", Math.round(tx.amountCents / tx.goldGrams));
        gt.put("amount_cents", tx.amountCents);
        gt.put("prev_avg_cost", tx.goldPrevAvgCost);
        gt.put("occurred_at", tx.occurredAt > 0 ? tx.occurredAt : now);
        String dKey = (tx.goldDedupeKey != null && tx.goldDedupeKey.length() > 0)
                ? tx.goldDedupeKey : uniqueKey("gold:undo:" + tx.id);
        gt.put("dedupe_key", dKey);
        gt.put("source_app", src);
        String matched = (tx.goldMatchedSources != null && tx.goldMatchedSources.length() > 0)
                ? tx.goldMatchedSources : ("|" + src + "|");
        gt.put("matched_sources", matched);
        gt.put("preferred_lot_id", Math.max(0L, tx.goldPreferredLotId));
        gt.put("created_at", now);
        long inserted = db.insertWithOnConflict("gold_trades", null, gt, SQLiteDatabase.CONFLICT_IGNORE);
        if (inserted <= 0 && tx.goldTradeId > 0) {
            gt.remove("id");
            inserted = db.insertWithOnConflict("gold_trades", null, gt, SQLiteDatabase.CONFLICT_IGNORE);
        }
        if (inserted <= 0) {
            return false;
        }
        return replayGoldHolding(db, holding.id);
    }

    private boolean syncGoldTradeOnUpdate(SQLiteDatabase db, Transaction oldTx, Transaction newTx) {
        if (oldTx == null || newTx == null || newTx.id <= 0) return true;
        long holdingId = 0;
        String direction = "";
        double oldGrams = 0;
        long oldAmountCents = 0;
        long oldOccurredAt = 0;
        try (Cursor c = db.query("gold_trades",
                new String[]{"holding_id", "direction", "grams", "amount_cents", "occurred_at"},
                "tx_id=?", new String[]{String.valueOf(newTx.id)}, null, null, null, "1")) {
            if (!c.moveToFirst()) return true;
            holdingId = c.getLong(0);
            direction = c.getString(1);
            oldGrams = c.getDouble(2);
            oldAmountCents = c.getLong(3);
            oldOccurredAt = c.getLong(4);
        }
        InvestmentHolding holding = investmentById(db, holdingId);
        if (holding == null) {
            db.delete("gold_trades", "tx_id=?", new String[]{String.valueOf(newTx.id)});
            syncInvestmentAccountBalances(db);
            return true;
        }
        boolean amountChanged = oldAmountCents != newTx.amountCents;
        boolean timeChanged = oldOccurredAt != newTx.occurredAt;
        if (!amountChanged && !timeChanged) {
            syncInvestmentAccountBalances(db);
            return true;
        }
        // 保留既有克重，避免仅修正金额/价差时因最新金价变动而误改历史持仓克重
        double newGrams = oldGrams;
        if (amountChanged && oldGrams <= 0) {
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
        gt.put("occurred_at", newTx.occurredAt);
        db.update("gold_trades", gt, "tx_id=?", new String[]{String.valueOf(newTx.id)});
        if (Math.abs(newGrams - oldGrams) > 0.0001 && newGrams > 0) {
            String tag = ("buy".equals(direction) ? "买金 " : "卖金 ") + formatGrams(newGrams);
            ContentValues tv = new ContentValues();
            tv.put("confirm_tag", tag);
            tv.put("tags", tag);
            db.update("transactions", tv, "id=?", new String[]{String.valueOf(newTx.id)});
        }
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
        String normalized = normalizeInvestmentType(assetType);
        for (InvestmentHolding holding : queryInvestments(getReadableDatabase(), normalized)) {
            if (normalized == null && holding.isYuebao()) {
                continue;
            }
            total += holding.grossValueCents();
        }
        return total;
    }

    long totalInvestmentProfitCents(String assetType) {
        long total = 0;
        String normalized = normalizeInvestmentType(assetType);
        for (InvestmentHolding holding : queryInvestments(getReadableDatabase(), normalized)) {
            if (normalized == null && holding.isYuebao()) {
                continue;
            }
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
            if (learnHabit && old.confirmStatus == Transaction.CONFIRM_PENDING
                    && cleanTag.length() > 0
                    && ("expense".equals(old.type) || "income".equals(old.type) || "refund".equals(old.type))) {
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
            if (involvesDerivedInvestmentAccount(old)) {
                syncInvestmentAccountBalances(db);
            }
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
        boolean incomingExplicit = SmartPurposePredictor.hasExplicitMerchant(incomingMerchant, incoming.sourceApp);
        boolean matchExplicit = SmartPurposePredictor.hasExplicitMerchant(matchMerchant, match.sourceApp);
        if ((incomingExplicit && !matchExplicit)
                || (incomingExplicit == matchExplicit && incomingMerchant.length() > matchMerchant.length())) {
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

    /**
     * 按明确账单 ID 执行跨源融合；支持在银行卡实扣校正时原子迁移账户（回退原账户余额并扣减真实银行卡），
     * 以及将银行端识别为普通入账的同笔钱包退款升级为 refund。
     */
    boolean fuseTransactionById(long targetId, Transaction incoming, boolean migrateAccount, boolean upgradeToRefund) {
        if (targetId <= 0 || incoming == null || incoming.amountCents <= 0) {
            return false;
        }
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Transaction old = transactionById(db, targetId);
            if (old == null || old.confirmStatus == Transaction.CONFIRM_IGNORED
                    || old.amountCents != incoming.amountCents
                    || "transfer".equals(old.type) || "adjustment".equals(old.type)) {
                return false;
            }
            boolean canMigrate = migrateAccount
                    && incoming.accountName != null
                    && incoming.accountName.trim().length() > 0
                    && !"未确认账户".equals(incoming.accountName)
                    && !incoming.accountName.equals(old.accountName)
                    && !isDerivedInvestmentAccount(old.accountName)
                    && !isDerivedInvestmentAccount(incoming.accountName);

            Transaction updated = copyTransaction(old);
            ContentValues values = new ContentValues();
            boolean changed = false;

            if (canMigrate) {
                updated.accountName = incoming.accountName.trim();
                values.put("account_name", updated.accountName);
                if (incoming.sourceApp != null && !incoming.sourceApp.trim().isEmpty()) {
                    updated.sourceApp = incoming.sourceApp.trim();
                    values.put("source_app", updated.sourceApp);
                }
                changed = true;
            }

            if (upgradeToRefund && "income".equals(old.type)) {
                updated.type = "refund";
                values.put("type", "refund");
                if (updated.category == null || updated.category.isEmpty() || "其它".equals(updated.category)) {
                    updated.category = "退款";
                    values.put("category", "退款");
                }
                changed = true;
            }

            String incomingMerchant = incoming.merchant == null ? "" : incoming.merchant.trim();
            String oldMerchant = old.merchant == null ? "" : old.merchant.trim();
            boolean oldExplicit = SmartPurposePredictor.hasExplicitMerchant(oldMerchant, old.sourceApp);
            boolean newExplicit = SmartPurposePredictor.hasExplicitMerchant(incomingMerchant, incoming.sourceApp);
            if (newExplicit && (!oldExplicit || incomingMerchant.length() > oldMerchant.length())) {
                updated.merchant = incomingMerchant;
                values.put("merchant", incomingMerchant);
                changed = true;
            } else if (!oldExplicit && !incomingMerchant.isEmpty()
                    && incomingMerchant.length() > oldMerchant.length()
                    && !incomingMerchant.equals(updated.accountName)) {
                updated.merchant = incomingMerchant;
                values.put("merchant", incomingMerchant);
                changed = true;
            }

            String oldNote = old.note == null ? "" : old.note.trim();
            String mergedNote = appendText(old.note, incoming.note);
            if (!mergedNote.equals(oldNote)) {
                updated.note = mergedNote;
                values.put("note", mergedNote);
                changed = true;
            }

            String oldRaw = old.rawText == null ? "" : old.rawText.trim();
            String mergedRaw = appendText(old.rawText, incoming.rawText);
            if (!mergedRaw.equals(oldRaw)) {
                updated.rawText = mergedRaw;
                values.put("raw_text", mergedRaw);
                changed = true;
            }

            if (changed) {
                if (canMigrate) {
                    applyTransactionToAccount(db, old, -1);
                }
                values.put("updated_at", System.currentTimeMillis());
                int rows = db.update("transactions", values, "id=? AND confirm_status<>2",
                        new String[]{String.valueOf(targetId)});
                if (rows <= 0) {
                    return false;
                }
                if (canMigrate) {
                    applyTransactionToAccount(db, updated, 1);
                }
            }
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    private static Transaction copyTransaction(Transaction src) {
        Transaction copy = new Transaction();
        copy.id = src.id;
        copy.type = src.type;
        copy.amountCents = src.amountCents;
        copy.sourceApp = src.sourceApp;
        copy.accountName = src.accountName;
        copy.targetAccountName = src.targetAccountName;
        copy.category = src.category;
        copy.merchant = src.merchant;
        copy.note = src.note;
        copy.tags = src.tags;
        copy.rawText = src.rawText;
        copy.notificationKey = src.notificationKey;
        copy.bookId = src.bookId;
        copy.reimbursement = src.reimbursement;
        copy.refundOriginalId = src.refundOriginalId;
        copy.occurredAt = src.occurredAt;
        copy.createdAt = src.createdAt;
        copy.updatedAt = src.updatedAt;
        copy.confirmStatus = src.confirmStatus;
        copy.confirmTag = src.confirmTag;
        copy.confirmedAt = src.confirmedAt;
        return copy;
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

    List<SmartHabit> queryMerchantHabits(String merchantKey) {
        ArrayList<SmartHabit> results = new ArrayList<>();
        String key = merchantKey == null ? "" : merchantKey.trim();
        if (key.isEmpty()) return results;
        try (Cursor cursor = getReadableDatabase().query(
                "smart_habits", null, "merchant_key=?", new String[]{key},
                null, null, "hit_count DESC, last_used_at DESC, id DESC")) {
            while (cursor.moveToNext()) {
                results.add(smartHabitFromCursor(cursor));
            }
        }
        return results;
    }

    List<SmartHabit> queryAllSmartHabits() {
        ArrayList<SmartHabit> results = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                "smart_habits", null, "merchant_key<>''", null,
                null, null, "hit_count DESC, last_used_at DESC, id DESC", "120")) {
            while (cursor.moveToNext()) {
                results.add(smartHabitFromCursor(cursor));
            }
        }
        return results;
    }

    boolean deleteSmartHabit(long id) {
        if (id <= 0) return false;
        return getWritableDatabase().delete("smart_habits", "id=?", new String[]{String.valueOf(id)}) > 0;
    }

    void learnFromEdit(Transaction tx) {
        if (tx == null || tx.amountCents <= 0) return;
        if (!("expense".equals(tx.type) || "income".equals(tx.type) || "refund".equals(tx.type))) return;
        if (!SmartPurposePredictor.hasExplicitMerchant(tx.merchant, tx.sourceApp)) return;
        String cat = tx.category == null ? "" : tx.category.trim();
        if (cat.isEmpty() || "其它".equals(cat)) return;
        String tag = (tx.confirmTag != null && !tx.confirmTag.trim().isEmpty()) ? tx.confirmTag.trim() : cat;
        String merchantKey = normalizeMerchantKey(tx.merchant, tx.sourceApp);
        if (merchantKey.isEmpty()) return;
        long when = tx.occurredAt > 0 ? tx.occurredAt : System.currentTimeMillis();
        recordSmartHabit(merchantKey, computeTimeSlot(when), computeAmountBucket(tx.amountCents), cat, tag);
    }

    private SmartHabit smartHabitFromCursor(Cursor cursor) {
        SmartHabit habit = new SmartHabit();
        habit.id = cursor.getLong(cursor.getColumnIndexOrThrow("id"));
        habit.merchantKey = cursor.getString(cursor.getColumnIndexOrThrow("merchant_key"));
        habit.timeSlot = cursor.getInt(cursor.getColumnIndexOrThrow("time_slot"));
        habit.amountBucket = cursor.getInt(cursor.getColumnIndexOrThrow("amount_bucket"));
        habit.category = cursor.getString(cursor.getColumnIndexOrThrow("category"));
        habit.purposeTag = cursor.getString(cursor.getColumnIndexOrThrow("purpose_tag"));
        habit.hitCount = cursor.getInt(cursor.getColumnIndexOrThrow("hit_count"));
        habit.lastUsedAt = cursor.getLong(cursor.getColumnIndexOrThrow("last_used_at"));
        return habit;
    }

    static final class MerchantStat {
        String name;
        int count;
        long totalCents;
    }

    static final class SpendingInsight {
        long thisMonthExpenseCents;
        long lastMonthSamePeriodExpenseCents;
        long dailyAvgCents;
        long projectedMonthEndCents;
        long budgetCents;
        int elapsedDays;
        int totalDaysInMonth;
        int txCount;
        List<Map.Entry<String, Long>> topCategories = new ArrayList<>();
        List<MerchantStat> topMerchants = new ArrayList<>();
    }

    SpendingInsight computeMonthlyInsight(long nowMs) {
        long now = nowMs > 0 ? nowMs : System.currentTimeMillis();
        long[] curRange = monthRange(now);
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now);
        int dayOfMonth = Math.max(1, cal.get(Calendar.DAY_OF_MONTH));
        int totalDays = Math.max(dayOfMonth, cal.getActualMaximum(Calendar.DAY_OF_MONTH));

        Calendar prevStart = Calendar.getInstance();
        prevStart.setTimeInMillis(curRange[0]);
        prevStart.add(Calendar.MONTH, -1);
        long prevStartMs = prevStart.getTimeInMillis();
        long elapsedMs = Math.max(0L, now - curRange[0]);
        Calendar prevMonthEnd = (Calendar) prevStart.clone();
        prevMonthEnd.add(Calendar.MONTH, 1);
        long prevSamePeriodEndMs = Math.min(prevMonthEnd.getTimeInMillis(), prevStartMs + elapsedMs);

        SpendingInsight insight = new SpendingInsight();
        insight.elapsedDays = dayOfMonth;
        insight.totalDaysInMonth = totalDays;
        insight.thisMonthExpenseCents = Math.max(0L, netExpenseBetween(curRange[0], curRange[1]));
        insight.lastMonthSamePeriodExpenseCents = Math.max(0L, netExpenseBetween(prevStartMs, prevSamePeriodEndMs));
        insight.dailyAvgCents = insight.thisMonthExpenseCents / dayOfMonth;
        insight.projectedMonthEndCents = Math.round(insight.thisMonthExpenseCents * (double) totalDays / dayOfMonth);

        BudgetProgress bp = currentMonthBudgetProgress(TOTAL_BUDGET_CATEGORY, now);
        insight.budgetCents = bp != null ? bp.budgetCents : 0L;

        Map<String, Long> byCat = expenseByCategoryBetween(curRange[0], curRange[1]);
        int catLimit = 0;
        for (Map.Entry<String, Long> entry : byCat.entrySet()) {
            if (entry.getValue() == null || entry.getValue() <= 0) continue;
            insight.topCategories.add(entry);
            if (++catLimit >= 3) break;
        }

        Map<String, MerchantStat> merchantMap = new LinkedHashMap<>();
        int count = 0;
        try (Cursor c = getReadableDatabase().query(
                "transactions", new String[]{"type", "merchant", "source_app", "amount_cents"},
                "type IN ('expense','refund') AND occurred_at>=? AND occurred_at<? AND confirm_status<>2",
                new String[]{String.valueOf(curRange[0]), String.valueOf(curRange[1])},
                null, null, "occurred_at DESC")) {
            while (c.moveToNext()) {
                String txType = c.getString(0);
                boolean isRefund = "refund".equals(txType);
                if (!isRefund) count++;
                String m = c.getString(1);
                String src = c.getString(2);
                long amt = c.getLong(3);
                if (!SmartPurposePredictor.hasExplicitMerchant(m, src)) continue;
                String label = m.trim();
                MerchantStat stat = merchantMap.get(label);
                if (stat == null) {
                    stat = new MerchantStat();
                    stat.name = label;
                    merchantMap.put(label, stat);
                }
                if (isRefund) {
                    stat.totalCents -= amt;
                } else {
                    stat.count++;
                    stat.totalCents += amt;
                }
            }
        }
        insight.txCount = count;
        List<MerchantStat> merchants = new ArrayList<>();
        for (MerchantStat st : merchantMap.values()) {
            if (st.totalCents > 0) merchants.add(st);
        }
        Collections.sort(merchants, new Comparator<MerchantStat>() {
            @Override
            public int compare(MerchantStat a, MerchantStat b) {
                int byAmt = Long.compare(b.totalCents, a.totalCents);
                return byAmt != 0 ? byAmt : Integer.compare(b.count, a.count);
            }
        });
        for (int i = 0; i < Math.min(3, merchants.size()); i++) {
            insight.topMerchants.add(merchants.get(i));
        }
        return insight;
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
                now, total);
        long rawSpent = total
                ? netExpenseBetween(range[0], range[1])
                : categoryExpenseBetween(cleanCategory, range[0], range[1]);
        long spent = Math.max(0L, rawSpent);
        BudgetProgress progress = new BudgetProgress();
        progress.budgetCents = budget == null ? 0 : budget.amountCents;
        progress.alertThreshold = (budget != null && budget.alertThreshold > 0 && budget.alertThreshold <= 100)
                ? budget.alertThreshold : 80;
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

    private Budget findCurrentBudget(SQLiteDatabase db, String category, long nowMillis, boolean total) {
        String catCond = total ? "(category IS NULL OR category='' OR category=?)" : "category=?";
        String whereCur = "period='month' AND start_at<=? AND end_at>? AND " + catCond;
        String[] argsCur = new String[]{String.valueOf(nowMillis), String.valueOf(nowMillis), category};
        Budget found = queryOneBudget(db, whereCur, argsCur);
        if (found != null) return found;
        // 跨月自动沿用最近一次设置的月度预算，直到用户主动修改或删除
        String whereLatest = "period='month' AND " + catCond;
        return queryOneBudget(db, whereLatest, new String[]{category});
    }

    private Budget queryOneBudget(SQLiteDatabase db, String where, String[] args) {
        try (Cursor cursor = db.query("budgets", null, where, args, null, null, "start_at DESC, id DESC", "1")) {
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
        int alertThreshold = 80;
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
            Transaction linked = transactionById(log.txId);
            if (linked != null && linked.confirmStatus != Transaction.CONFIRM_IGNORED) {
                return linked;
            }
            return null;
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
            transaction.notificationKey = uniqueKey("manual");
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
        if ("transfer".equals(transaction.type)) {
            String toAccount = transaction.targetAccountName != null && transaction.targetAccountName.length() > 0
                    ? transaction.targetAccountName : transaction.merchant;
            if (toAccount != null && toAccount.length() > 0 && !transaction.accountName.equals(toAccount)) {
                if (!isDerivedInvestmentAccount(transaction.accountName)) {
                    ensureAccount(db, transaction.accountName);
                    db.execSQL("UPDATE accounts SET balance_cents=balance_cents-? WHERE name=?",
                            new Object[]{transaction.amountCents * direction, transaction.accountName});
                }
                if (!isDerivedInvestmentAccount(toAccount)) {
                    ensureAccount(db, toAccount);
                    db.execSQL("UPDATE accounts SET balance_cents=balance_cents+? WHERE name=?",
                            new Object[]{transaction.amountCents * direction, toAccount});
                }
            }
            return;
        }
        if (isDerivedInvestmentAccount(transaction.accountName)) {
            return;
        }
        ensureAccount(db, transaction.accountName);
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

    private static boolean looksLikeInternalTransferOut(String text, String toAccount, boolean walletOrTransit) {
        String raw = text == null ? "" : text;
        if (containsAny(raw, "提现", "余额宝转出") && containsAny(raw, toAccount, "银行", "银行卡")) {
            return true;
        }
        if (walletOrTransit) {
            if ("长安通互联互通卡".equals(toAccount)) {
                return containsAny(raw, "长安通", "交通卡", "互联互通", "充值", "一卡通");
            }
            if ("微信零钱".equals(toAccount)) {
                return containsAny(raw, "零钱", "充值", "微信充值", "财付通") && !containsAny(raw, "商户", "外卖", "扫码");
            }
            if ("支付宝余额".equals(toAccount)) {
                return containsAny(raw, "余额宝", "支付宝余额", "充值", "转入余额") && !containsAny(raw, "商户", "外卖", "扫码");
            }
        }
        if (containsAny(raw, "微信", "财付通", "支付宝", "淘宝", "天猫", "美团", "饿了么", "外卖", "商户")) {
            return false;
        }
        return containsAny(raw, "跨行", "转账", "代扣", "网络支付", "转出", toAccount)
                && containsAny(raw, "银行", "银行卡", "支出", "扣款", "转出", "付款", "支付");
    }

    private static boolean looksLikeInternalTransferIn(String text, String fromAccount, boolean walletOrTransit) {
        String raw = text == null ? "" : text;
        if (walletOrTransit) {
            return containsAny(raw, "充值", "转入", "存入", "到账", "入账", "充卡", fromAccount);
        }
        if (containsAny(raw, "工资", "薪资", "退款", "红包", "商户")) {
            return false;
        }
        return containsAny(raw, "转账", "跨行", "转入", "入账", "到账", "来账", "增加", fromAccount);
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

    private static String safeStr(String value) {
        return value == null ? "" : value;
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
