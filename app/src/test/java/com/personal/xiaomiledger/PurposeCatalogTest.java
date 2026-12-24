package com.personal.xiaomiledger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class PurposeCatalogTest {
    private static List<Category> rows(String type) {
        List<Category> rows = new ArrayList<>();
        for (String name : PurposeCatalog.defaults(type)) rows.add(row(name, ""));
        return rows;
    }

    private static Category row(String name, String parent) {
        Category row = new Category();
        row.name = name;
        row.parentName = parent;
        return row;
    }

    private static Transaction bill(String type, String category, String tag) {
        Transaction tx = new Transaction();
        tx.type = type;
        tx.category = category;
        tx.confirmTag = tag;
        tx.tags = tag;
        tx.amountCents = 3003;
        tx.sourceApp = "微信";
        tx.merchant = "测试商户";
        return tx;
    }

    @Test public void visibleCustomChoiceDoesNotRequireARecognizedMerchant() {
        List<Category> rows = rows("expense");
        PurposeCatalog initial = new PurposeCatalog("expense", rows);
        Purpose ai = initial.resolve("　AI  ", "");
        assertEquals(new Purpose("AI", "AI"), ai);
        for (int i = 0; i < 17; i++) rows.add(row("自定义" + i, ""));
        rows.add(row(ai.tag, ""));
        PurposeCatalog catalog = new PurposeCatalog("expense", rows);
        Transaction tx = bill("expense", "其它", "");
        tx.merchant = "招商银行";
        List<SmartPurposePredictor.PurposeSuggestion> all =
                SmartPurposePredictor.rank(catalog, tx, null, Collections.emptyList());
        assertTrue(all.size() > 12);
        assertTrue(SmartPurposePredictor.quickChoices(all, catalog, 11).stream()
                .anyMatch(s -> "AI".equals(s.tag) && "AI".equals(s.category)));
        assertTrue(catalog.categories.contains("AI"));
        assertEquals(ai, catalog.resolve("ai", ""));
        assertFalse(new PurposeCatalog("income", rows("income")).options.contains(ai));
        assertFalse(HabitStore.shouldLearn(null, tx));
    }

    @Test public void subPurposeRemainsUnderItsBudgetCategory() {
        List<Category> rows = rows("expense");
        rows.add(row("AI", "学习"));
        PurposeCatalog catalog = new PurposeCatalog("expense", rows);
        assertEquals(new Purpose("学习", "AI"), catalog.resolve("AI", ""));
        assertEquals(new Purpose("三餐", "晚餐"), catalog.resolve(" 晚餐 ", ""));
        assertEquals(new Purpose("零食", "饮品"), catalog.resolve("饮品", "零食"));
        assertFalse(catalog.categories.contains("AI"));
        assertFalse(catalog.categories.contains("晚餐"));
        assertTrue(catalog.tags("学习").contains("AI"));
        assertThrows(IllegalArgumentException.class, () -> catalog.resolve("AI", "娱乐"));
        assertThrows(IllegalArgumentException.class, () -> catalog.resolve("　 ", ""));
        assertThrows(IllegalArgumentException.class, () -> catalog.resolve("总预算", ""));
    }

    @Test public void changingFinePurposeKeepsParentAndIndependentTags() {
        Transaction old = bill("expense", "三餐", "晚餐");
        Transaction next = bill("expense", "", "");
        new Purpose("三餐", "午餐").applyTo(next, old);
        assertEquals("三餐", next.category);
        assertEquals("午餐", next.confirmTag);
        assertEquals("午餐", next.tags);
        assertTrue(HabitStore.shouldLearn(old, next));
        old.tags = "出差报销";
        new Purpose("学习", "AI").applyTo(next, old);
        assertEquals("学习", next.category);
        assertEquals("AI", next.confirmTag);
        assertEquals("出差报销", next.tags);
    }

    @Test public void noteOnlyEditPreservesOldAndMissingCategoriesWithoutLearning() {
        for (String name : new String[]{null, "", "  ", "旧版分类", " 三餐 "}) {
            Transaction old = bill("expense", name, "");
            Transaction next = bill("expense", "", "");
            next.note = "已修改";
            Purpose.of(old).applyTo(next, old);
            assertEquals(name, next.category);
            assertEquals("", next.confirmTag);
            assertFalse(HabitStore.shouldLearn(old, next));
        }
        Transaction old = bill("expense", "交通", "交通");
        old.confirmStatus = Transaction.CONFIRM_PENDING;
        assertTrue(HabitStore.shouldLearn(old, bill("expense", "交通", "交通")));
    }

    @Test public void refundUsesExpenseCatalogAndCannotTrainIncome() {
        Transaction tx = bill("refund", "三餐", "退款");
        List<SmartPurposePredictor.PurposeSuggestion> all = SmartPurposePredictor.predict(null, tx);
        assertEquals("三餐", all.get(0).displayLabel());
        assertTrue(all.stream().allMatch(s -> "退款".equals(s.tag)));
        assertFalse(all.stream().anyMatch(s -> "工资".equals(s.category)));
        assertTrue(all.stream().anyMatch(s -> "衣服".equals(s.category)));
        assertFalse(HabitStore.shouldLearn(null, tx));
        new Purpose("日用品", "洗澡").applyTo(tx, null);
        assertEquals("退款", tx.confirmTag);
        assertEquals("日用品", tx.category);
    }

    @Test public void previewOnlyRuleWinsWithoutAutomaticConfirmation() {
        Transaction tx = bill("expense", "其它", "");
        tx.merchant = "瑞幸";
        SmartRuleStore.CustomRule rule = new SmartRuleStore.CustomRule("瑞幸", "expense", "娱乐", "饮品", false);
        assertNull(SmartPurposePredictor.automaticRule(rule));
        List<SmartPurposePredictor.PurposeSuggestion> result = SmartPurposePredictor.rank(
                new PurposeCatalog("expense", rows("expense")), tx, rule, Collections.emptyList());
        assertEquals("娱乐", result.get(0).category);
        assertEquals(2L, result.stream().filter(s -> "饮品".equals(s.tag)).count());
        rule.autoConfirm = true;
        assertEquals("娱乐", SmartPurposePredictor.automaticRule(rule).category);
    }

    @Test public void userDefinedIncomeAndExpenseHabitsStaySeparateEvenWithSameTag() {
        List<Category> rows = rows("income");
        rows.add(row("投稿", ""));
        Transaction tx = bill("income", "其它", "");
        TransactionStore.SmartHabit habit = new TransactionStore.SmartHabit();
        habit.category = "投稿";
        habit.purposeTag = "稿费";
        habit.hitCount = 4;
        PurposeCatalog catalog = new PurposeCatalog(tx.type, rows);
        habit.type = "expense";
        assertFalse(SmartPurposePredictor.rank(catalog, tx, null, Collections.singletonList(habit))
                .stream().anyMatch(s -> "稿费".equals(s.tag)));
        habit.type = "income";
        assertEquals("稿费", SmartPurposePredictor.rank(catalog, tx, null, Collections.singletonList(habit)).get(0).tag);
    }
}
