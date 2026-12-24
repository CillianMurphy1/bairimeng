package com.personal.xiaomiledger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class ExpenseTrendTest {
    private static long month(int year, int number) {
        Calendar date = Calendar.getInstance();
        date.clear();
        date.set(year, number - 1, 1);
        return date.getTimeInMillis();
    }

    private static ExpenseBreakdown amounts(String category, long cents) {
        return new ExpenseBreakdown(Collections.singletonList(
                new ExpenseBreakdown.Group(category, cents, Math.max(-cents, 0), 1)));
    }

    @Test public void calendarMonthsCrossNewYearAndLeapDayWithoutRepeatingQueries() {
        List<Long> calls = new ArrayList<>();
        ExpenseTrend.Query query = (start, end) -> {
            calls.add(start);
            assertEquals(end, TransactionStore.monthRange(start)[1]);
            return amounts("学习", 1);
        };
        ExpenseTrend trend = new ExpenseTrend(month(2024, 4) - 1, null, query);
        assertEquals(6, calls.size());
        assertEquals(month(2023, 10), trend.months[0].start);
        assertEquals(month(2024, 2), trend.months[4].start);
        assertEquals(month(2024, 3), trend.months[4].end);
        assertEquals(month(2024, 4), trend.selected().end);
        ExpenseTrend next = new ExpenseTrend(trend.selected().end, trend, query);
        assertSame(trend.selected(), next.months[4]);
        assertEquals(7, calls.size());
        new ExpenseTrend.Series(next, "学习", month(2024, 4));
        new ExpenseTrend.Series(next, null, month(2024, 4));
        assertEquals(7, calls.size());
        new ExpenseTrend(next.selected().start, null, query);
        assertEquals(13, calls.size());
    }

    @Test public void averageSkipsLeadingEmptyMonthsAndUnfinishedMonthsButIncludesGapsAndRefunds() {
        long now = month(2026, 5) + 1000;
        ExpenseTrend trend = new ExpenseTrend(month(2026, 6), null, (start, end) -> {
            if (start == month(2026, 1)) return amounts("交通", 2000);
            if (start == month(2026, 2)) return amounts("三餐", 10001);
            if (start == month(2026, 3)) return new ExpenseBreakdown(Collections.emptyList());
            if (start == month(2026, 4)) return amounts("三餐", -3000);
            return amounts("三餐", 90000);
        });
        assertTrue(trend.categories.containsAll(Arrays.asList("交通", "三餐")));
        ExpenseTrend.Series all = new ExpenseTrend.Series(trend, null, now);
        assertEquals(4, all.completedCount);
        assertEquals(2250, all.averageCents);
        ExpenseTrend.Series meals = new ExpenseTrend.Series(trend, "三餐", now);
        assertNull(meals.values[0]);
        assertNull(meals.values[2]);
        assertEquals(3, meals.completedCount);
        assertEquals(2334, meals.averageCents);
        assertEquals(-3000, meals.low);
        assertEquals(90000, meals.high);
        assertEquals(0, new ExpenseTrend.Series(trend, "无记录", now).completedCount);
    }

    @Test public void exactOffsetsDifferFromEmptyMonthsAndLastCompleteMonthIsIncluded() {
        long now = month(2026, 1);
        ExpenseTrend trend = new ExpenseTrend(now, null, (start, end) -> {
            if (start == month(2025, 11)) {
                return new ExpenseBreakdown(Collections.singletonList(
                        new ExpenseBreakdown.Group("购物", 0, 1000, 2)));
            }
            if (start == month(2025, 12)) return amounts("购物", -301);
            return new ExpenseBreakdown(Collections.emptyList());
        });
        ExpenseTrend.Series series = new ExpenseTrend.Series(trend, "购物", now);
        assertNull(series.values[2]);
        assertEquals(2, series.values[3].count);
        assertEquals(0, series.values[3].netCents);
        assertEquals(2, series.completedCount);
        assertEquals(-151, series.averageCents);
        assertFalse(BudgetActivity.canPrefill("购物", series.averageCents));
        assertFalse(BudgetActivity.canPrefill(null, 0));
        assertTrue(BudgetActivity.canPrefill(null, 1));
        assertFalse(BudgetActivity.canPrefill("总预算", 1));
        assertFalse(BudgetActivity.canPrefill("购物", 100_000_000_001L));
    }

    @Test public void donutNeverClosesWithTwoAdjacentSectorsOfTheSameColor() {
        List<ExpenseBreakdown.Group> groups = new ArrayList<>();
        groups.add(new ExpenseBreakdown.Group("退款", -1000, 1000, 1));
        for (int n = 1; n <= 30; n++) {
            groups.add(new ExpenseBreakdown.Group(String.valueOf(n), 100, 0, 1));
            ExpenseBreakdown breakdown = new ExpenseBreakdown(groups);
            if (n < 2) continue;
            for (int i = 0; i < n; i++) {
                assertNotEquals(breakdown.paletteIndex(i, 9), breakdown.paletteIndex((i + 1) % n, 9));
            }
        }
    }
}
