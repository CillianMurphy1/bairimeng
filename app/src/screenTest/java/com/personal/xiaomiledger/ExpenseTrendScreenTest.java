package com.personal.xiaomiledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.Calendar;
import java.util.function.Predicate;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "zh-rCN-w320dp-h640dp-xhdpi")
public class ExpenseTrendScreenTest {
    private final Context app = RuntimeEnvironment.getApplication();
    private final TransactionStore store = new TransactionStore(app);

    @After public void close() {
        store.close();
    }

    private static View find(View root, Predicate<View> match) {
        if (match.test(root)) return root;
        if (root instanceof ViewGroup) {
            ViewGroup children = (ViewGroup) root;
            for (int i = 0; i < children.getChildCount(); i++) {
                View hit = find(children.getChildAt(i), match);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    private static View text(View root, String part) {
        return find(root, v -> v instanceof TextView && ((TextView) v).getText().toString().contains(part));
    }

    private static View root(ActivityController<? extends Activity> screen) {
        shadowOf(Looper.getMainLooper()).idle();
        return screen.get().getWindow().getDecorView();
    }

    private static long month(int month) {
        Calendar date = Calendar.getInstance();
        date.clear();
        date.set(2024, month, 1);
        return date.getTimeInMillis();
    }

    private long manualExpense(String category, String tag) {
        Transaction tx = new Transaction();
        tx.type = "expense";
        tx.category = category;
        tx.confirmTag = tag;
        tx.sourceApp = "手动";
        tx.amountCents = 8000;
        tx.accountName = "未确认账户";
        tx.occurredAt = month(Calendar.JANUARY) + 1000;
        tx.notificationKey = TransactionStore.uniqueKey("test");
        long id = store.insert(tx);
        assertTrue(id > 0);
        return id;
    }

    private ActivityController<StatsActivity> filter(String category) {
        ActivityController<StatsActivity> stats = Robolectric.buildActivity(StatsActivity.class,
                StatsActivity.intentForMonth(app, month(Calendar.FEBRUARY))).setup();
        assertTrue(text(root(stats), "全部分类").performClick());
        shadowOf(Looper.getMainLooper()).idle();
        ListView choices = ShadowAlertDialog.getLatestAlertDialog().getListView();
        assertEquals(category, choices.getItemAtPosition(1));
        assertTrue(choices.performItemClick(choices.getChildAt(1), 1, choices.getItemIdAtPosition(1)));
        return stats;
    }

    @Test public void historicalCategoryDrillsIntoManualBillAndRefreshesAfterEditing() {
        long id = manualExpense("三餐", "晚餐");
        ActivityController<StatsActivity> stats = filter("三餐");
        assertNotNull(text(root(stats), "月均 ¥40.00"));
        stats.recreate();
        assertNotNull(text(root(stats), "三餐  ▾"));
        ExpenseTrendChart chart = (ExpenseTrendChart) find(root(stats), v -> v instanceof ExpenseTrendChart);
        assertEquals(6, chart.getChildCount());
        assertTrue(chart.getChildAt(0).getWidth() > 0);
        assertEquals(chart.getWidth(), chart.getChildAt(5).getRight());
        assertTrue(chart.getChildAt(5).getContentDescription().toString().contains("无记录"));
        assertTrue(chart.getChildAt(4).performClick());
        assertNotNull(text(root(stats), "2024年1月"));
        AlertDialog details = ShadowAlertDialog.getLatestAlertDialog();
        ListView list = details.getListView();
        assertEquals(1, list.getCount());
        View row = list.getAdapter().getView(0, null, list);
        assertNotNull(text(row, "晚餐"));
        assertNull(text(row, "手动"));
        stats.pause();
        Transaction edited = store.transactionById(id);
        edited.amountCents = 9900;
        assertTrue(store.update(edited));
        stats.resume();
        assertNotNull(text(root(stats), "月均 ¥99.00"));
        assertEquals(9900, ((Transaction) list.getItemAtPosition(0)).amountCents);
        stats.recreate();
        assertNotNull(text(root(stats), "2024年1月"));
        assertEquals(1, ShadowAlertDialog.getLatestAlertDialog().getListView().getCount());
        stats.pause().stop().destroy();
    }

    @Test public void suggestedBudgetNeverOverwritesAndUnsavedEditsSurviveResumeAndRecreation() {
        String category = "历史分类";
        manualExpense(category, category);
        store.saveMonthlyBudget("总预算", 50000);
        ActivityController<StatsActivity> stats = filter(category);
        assertTrue(text(root(stats), "按月均设预算").performClick());
        Intent intent = shadowOf(stats.get()).getNextStartedActivity();
        assertEquals(BudgetActivity.class.getName(), intent.getComponent().getClassName());
        stats.pause().stop().destroy();
        ActivityController<BudgetActivity> budget = Robolectric.buildActivity(BudgetActivity.class, intent).setup();
        Spinner spinner = (Spinner) find(root(budget), v -> v instanceof Spinner);
        EditText input = (EditText) find(root(budget), v -> v instanceof EditText);
        assertEquals(category, spinner.getSelectedItem());
        assertEquals("40.00", input.getText().toString());
        spinner.setSelection(0);
        input.setText("123.45");
        budget.pause().resume();
        assertEquals("123.45", ((EditText) find(root(budget), v -> v instanceof EditText)).getText().toString());
        budget.recreate();
        assertEquals("总预算", ((Spinner) find(root(budget), v -> v instanceof Spinner)).getSelectedItem());
        assertEquals("123.45", ((EditText) find(root(budget), v -> v instanceof EditText)).getText().toString());
        assertEquals(1, store.activeMonthlyBudgets(System.currentTimeMillis()).size());
        assertEquals(50000, store.currentMonthBudgetProgress("总预算", System.currentTimeMillis()).budgetCents);
        assertNotNull(find(root(budget), v -> v instanceof LinearLayout && ((LinearLayout) v).getWeightSum() == 100));
        assertNull(find(root(budget), v -> v instanceof LinearLayout && ((LinearLayout) v).getWeightSum() == 100
                && ((LinearLayout) v).getChildCount() > 0));
        assertTrue(text(root(budget), "保存预算").performClick());
        assertEquals(12345, store.currentMonthBudgetProgress("总预算", System.currentTimeMillis()).budgetCents);
        budget.recreate();
        assertEquals("", ((EditText) find(root(budget), v -> v instanceof EditText)).getText().toString());
        budget.pause().stop().destroy();
    }
}
