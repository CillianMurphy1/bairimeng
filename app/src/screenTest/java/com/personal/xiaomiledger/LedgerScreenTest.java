package com.personal.xiaomiledger;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.database.sqlite.SQLiteDatabase;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.util.Calendar;
import java.util.UUID;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowAlertDialog;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "zh-rCN-w393dp-h850dp-xxhdpi")
public class LedgerScreenTest {
    private final Context app = RuntimeEnvironment.getApplication();
    private TransactionStore store;

    @Before public void open() {
        store = new TransactionStore(app);
        store.getWritableDatabase();
    }

    @After public void close() { store.close(); }

    private static View find(View root, String text) {
        return find(root, v -> v instanceof TextView && ((TextView) v).getText().toString().contains(text));
    }

    private static View find(View root, java.util.function.Predicate<View> predicate) {
        if (predicate.test(root)) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View hit = find(group.getChildAt(i), predicate);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    private static void click(View root, String text) {
        View hit = find(root, text);
        assertNotNull("missing " + text, hit);
        while (!hit.isClickable() && hit.getParent() instanceof View) hit = (View)hit.getParent();
        assertTrue(hit.performClick());
        shadowOf(Looper.getMainLooper()).idle();
    }

    private long bill(String category, String tag, boolean pending) {
        Transaction tx = new Transaction();
        tx.type = "expense";
        tx.amountCents = 3003L;
        tx.sourceApp = "模拟银行";
        tx.accountName = "未确认账户";
        tx.category = category;
        tx.confirmTag = tag;
        tx.merchant = "测试银行";
        tx.note = "原始备注";
        tx.occurredAt = TransactionStore.monthRange(System.currentTimeMillis())[0] + 1000L;
        tx.createdAt = tx.occurredAt;
        tx.notificationKey = UUID.randomUUID().toString();
        long id = pending ? store.insertPending(tx) : store.insert(tx);
        assertTrue(id > 0);
        return id;
    }

    @Test public void customAndQueue() {
        long id = bill("其它", "", true);
        long next = bill("其它", "", true);
        ActivityController<QuickConfirmActivity> screen = Robolectric.buildActivity(QuickConfirmActivity.class,
                QuickConfirmActivity.intentForQueue(app, id)).setup();
        View root = screen.get().getWindow().getDecorView();
        click(root, "＋ 自定义");
        AlertDialog dlg = ShadowAlertDialog.getLatestAlertDialog();
        EditText field = (EditText) find(dlg.getWindow().getDecorView(), v -> v instanceof EditText);
        field.setText("AI");
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(store.categoryNames("expense").contains("AI"));
        assertFalse(store.categoryNames("income").contains("AI"));
        Transaction saved = store.transactionById(id);
        assertEquals("AI", saved.category);
        assertEquals("AI", saved.confirmTag);
        assertEquals("原始备注", saved.note);
        click(root,"AI");
        assertEquals("AI", store.transactionById(next).category);
        assertEquals(0, store.pendingCount());
        screen.pause().stop().destroy();
    }

    @Test public void editFinePurposeAndReviewStats() {
        long first = bill("三餐", "晚餐", false);
        bill("三餐", "午餐", false);
        ActivityController<StatsActivity> stats = Robolectric.buildActivity(StatsActivity.class,
                StatsActivity.intentForMonth(app, System.currentTimeMillis())).setup();
        View root = stats.get().getWindow().getDecorView();
        click(root, "2 笔 · 查看明细");
        AlertDialog details = ShadowAlertDialog.getLatestAlertDialog();
        ListView list = details.getListView();
        assertEquals(2, list.getCount());
        assertTrue(list.performItemClick(list.getChildAt(1), 1, list.getItemIdAtPosition(1)));
        Intent opened = shadowOf(stats.get()).getNextStartedActivity();
        assertEquals(EditTransactionActivity.class.getName(), opened.getComponent().getClassName());
        stats.pause();
        ActivityController<EditTransactionActivity> edit = Robolectric.buildActivity(EditTransactionActivity.class, opened).setup();
        View editor = edit.get().getWindow().getDecorView();
        shadowOf(Looper.getMainLooper()).idle();
        PurposeSelector selection = (PurposeSelector) find(editor, v -> v instanceof PurposeSelector);
        assertEquals(new Purpose("三餐", "晚餐"), selection.selected());
        Spinner fine = (Spinner)selection.getChildAt(3);
        select(fine, "早餐");
        click(editor, "保存");
        assertEquals("早餐", store.transactionById(first).confirmTag);
        assertEquals("三餐", store.transactionById(first).category);
        edit.pause().stop().destroy();
        stats.resume();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("早餐", ((Transaction)list.getItemAtPosition(1)).confirmTag);
        stats.pause();
        Transaction item = store.transactionById(first);
        item.category = "交通";
        item.confirmTag = "交通";
        assertTrue(store.update(item));
        stats.resume();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(details.isShowing());
        assertEquals(1, list.getCount());
        assertNotNull(find(root, "交通"));
        stats.pause().stop().destroy();
    }

    private void select(Spinner spinner, String value) {
        for (int i = 0; i < spinner.getCount(); i++) {
            if (value.equals(spinner.getItemAtPosition(i))) {
                spinner.setSelection(i);
                shadowOf(Looper.getMainLooper()).idle();
                return;
            }
        }
        fail("Missing " + value);
    }

    @Test public void customDetailsAndDuplicateRollback() {
        long id = bill("其它", "", true);
        Transaction tx = store.transactionById(id);
        Purpose purpose = store.catalog(tx.type).resolve("AI", "学习");
        assertTrue(store.confirmPurpose(tx, purpose, "新备注", true));
        assertFalse(store.confirmPurpose(tx, new Purpose("错", "错"), "重复", true));
        store.close();
        store = new TransactionStore(app);
        assertEquals("新备注", store.transactionById(id).note);
        assertEquals("学习", store.transactionById(id).category);
        assertEquals("AI", store.transactionById(id).confirmTag);
        assertFalse(store.categoryNames("expense").contains("错"));
        assertFalse(store.categoryNames("expense").contains("AI"));
        assertTrue(store.catalog("expense").tags("学习").contains("AI"));
    }

    @Test public void tapOnDonutOpensPendingBillInSelectedMonth() {
        long id = bill("三餐", "", true);
        Calendar month = Calendar.getInstance();
        month.set(2024, Calendar.FEBRUARY, 29, 15, 0, 0);
        store.getWritableDatabase().execSQL("UPDATE transactions SET occurred_at=? WHERE id=?",
                new Object[]{month.getTimeInMillis(), id});
        ActivityController<StatsActivity> stats = Robolectric.buildActivity(StatsActivity.class,
                StatsActivity.intentForMonth(app, month.getTimeInMillis())).setup();
        shadowOf(Looper.getMainLooper()).idle();
        View root = stats.get().getWindow().getDecorView();
        assertNotNull(find(root, "2024年2月"));
        View chart = find(root, v -> v.getClass().getSimpleName().equals("DonutChartView"));
        assertNotNull(chart);
        assertTrue(chart.getWidth() > 0);
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(1, 1 + action, action, chart.getWidth() * .9f,
                    chart.getHeight() * .5f, 0);
            assertTrue(chart.dispatchTouchEvent(event));
            event.recycle();
        }
        shadowOf(Looper.getMainLooper()).idle();
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(dialog);
        ListView list = dialog.getListView();
        assertEquals(1, list.getCount());
        assertTrue(list.performItemClick(list.getChildAt(0), 0, list.getItemIdAtPosition(0)));
        assertEquals(QuickConfirmActivity.class.getName(),
                shadowOf(stats.get()).getNextStartedActivity().getComponent().getClassName());
        stats.pause().stop().destroy();
    }

    @Test public void manualBillReusesSavedFinePurpose() {
        assertTrue(store.addPurpose("expense", new Purpose("学习", "AI")));
        ActivityController<AddBillActivity> manual = Robolectric.buildActivity(AddBillActivity.class).setup();
        View root = manual.get().getWindow().getDecorView();
        click(root, "学习");
        click(root, "细用途");
        ListView list = ShadowAlertDialog.getLatestAlertDialog().getListView();
        assertEquals("AI", list.getItemAtPosition(1));
        assertTrue(list.performItemClick(list.getChildAt(1), 1, list.getItemIdAtPosition(1)));
        View amount = find(root, v -> v instanceof Button && "3".contentEquals(((Button) v).getText()));
        assertNotNull(amount);
        amount.performClick();
        click(root, "保存");
        long[] range = TransactionStore.currentMonthRange();
        Transaction saved = store.categoryTransactionsBetween("学习", range[0], range[1]).get(0);
        assertEquals("AI", saved.confirmTag);
        assertEquals(300L, saved.amountCents);
        manual.pause().stop().destroy();
    }

    @Test public void upgradeLegacyData() {
        long id = bill("三餐", "晚餐", false);
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("DROP TABLE smart_habits");
        db.execSQL("CREATE TABLE smart_habits(id INTEGER PRIMARY KEY AUTOINCREMENT, merchant_key TEXT, time_slot INTEGER, amount_bucket INTEGER, category TEXT, purpose_tag TEXT, hit_count INTEGER, last_used_at INTEGER, UNIQUE(merchant_key,time_slot,amount_bucket,purpose_tag))");
        db.execSQL("INSERT INTO smart_habits VALUES(11,'店铺',2,3,'三餐','晚餐',6,500),(12,'店铺',2,3,'工资','工资',7,800),(13,'店铺',2,3,'其它','其它',3,600)");
        db.setVersion(13);
        store.close();
        store = new TransactionStore(app);
        assertEquals(14, store.getReadableDatabase().getVersion());
        assertEquals("晚餐", store.transactionById(id).confirmTag);
        assertEquals(3, store.queryAllSmartHabits().size());
        assertEquals(1, store.queryMerchantHabits("income", "店铺").size());
        assertEquals(1, store.queryMerchantHabits("expense", "店铺").size());
        assertEquals(6, store.queryMerchantHabits("expense", "店铺").get(0).hitCount);
        assertEquals(11, store.queryMerchantHabits("expense", "店铺").get(0).id);
    }

    @Test public void onlyRealChangesTrainHabitsAndNeverCrossDirections() {
        long id = bill("其它", "", true);
        Transaction tx = store.transactionById(id);
        tx.merchant = "测试书屋";
        tx.category = "学习";
        tx.confirmTag = "网课";
        tx.confirmStatus = Transaction.CONFIRM_CONFIRMED;
        assertTrue(store.update(tx));
        tx.note = "只改备注";
        assertTrue(store.update(tx));
        assertEquals(1, store.queryAllSmartHabits().get(0).hitCount);
        tx.category = "娱乐";
        assertTrue(store.update(tx));
        assertEquals(2, store.queryAllSmartHabits().size());
        tx.type = "income";
        tx.category = "稿费";
        tx.confirmTag = "写作";
        assertTrue(store.addPurpose("income", new Purpose("稿费", "")));
        assertTrue(store.update(tx));
        assertEquals(2, store.queryMerchantHabits("expense", "测试书屋").size());
        assertEquals(1, store.queryMerchantHabits("income", "测试书屋").size());
    }

    @Test public void allVisibleEntriesHaveMatchingCategoryTotals() {
        SQLiteDatabase db = store.getWritableDatabase();
        long now = System.currentTimeMillis();
        long[] range = TransactionStore.monthRange(now);
        db.beginTransaction();
        try {
            for (int i = 0; i < 205; i++) bill(" 三餐 ", "早餐", i % 2 == 0);
            long refund = bill("三餐", "退款", false);
            db.execSQL("UPDATE transactions SET type='refund' WHERE id=?", new Object[]{refund});
            long blank = bill("", "", false);
            db.execSQL("UPDATE transactions SET category=NULL WHERE id=?", new Object[]{blank});
            long ignored = bill("三餐", "", false);
            db.execSQL("UPDATE transactions SET confirm_status=2 WHERE id=?", new Object[]{ignored});
            long nextMonth = bill("三餐", "", false);
            db.execSQL("UPDATE transactions SET occurred_at=? WHERE id=?", new Object[]{range[1], nextMonth});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        ExpenseBreakdown stats = store.expenseBreakdownBetween(range[0], range[1]);
        assertEquals(2, stats.groups.size());
        assertEquals(206, store.categoryTransactionsBetween("三餐", range[0], range[1]).size());
        assertEquals(1, store.categoryTransactionsBetween("其它", range[0], range[1]).size());
        assertEquals(204L * 3003L, store.categoryExpenseBetween("三餐", range[0], range[1]));
        assertEquals(205L * 3003L, stats.netCents);
        assertEquals(stats.netCents, store.netExpenseBetween(range[0], range[1]));
    }
}
