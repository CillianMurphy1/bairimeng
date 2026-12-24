package com.personal.xiaomiledger;

import com.personal.xiaomiledger.ExpenseBreakdown.Group;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import org.junit.Test;

import static org.junit.Assert.*;

public class ExpenseBreakdownTest {
    @Test
    public void netTotalIncludesRefundOnlyAndOffsetGroupsWhileChartUsesPositiveNet() {
        Group meals = new Group("三餐", 7000, 3000, 2);
        Group offset = new Group("交通", 0, 1500, 2);
        Group refunds = new Group("购物", -9000, 9000, 1);
        ExpenseBreakdown stats = new ExpenseBreakdown(Arrays.asList(meals, offset, refunds));

        assertEquals(-2000, stats.netCents);
        assertEquals(7000, stats.positiveCents);
        assertEquals(13500, stats.refundCents);
        assertEquals(10000, meals.expenseCents());
        assertEquals(0, refunds.expenseCents());
        assertEquals(1500, stats.groups.get(1).expenseCents());
        assertEquals(2, stats.groups.get(1).count);
        assertSame(meals, stats.sectorAt(-40, 0, 40, 16));
    }

    @Test
    public void tapsFollowClockwiseArcsFromTwelveAndExcludeCenterAndOutside() {
        Group first = new Group("餐饮", 300, 0, 1);
        Group second = new Group("交通", 100, 0, 1);
        ExpenseBreakdown stats = new ExpenseBreakdown(Arrays.asList(first, second));
        assertEquals(270f, stats.degrees(first.netCents), 0f);
        assertSame(first, stats.sectorAt(0, -40, 40, 16));
        assertSame(first, stats.sectorAt(40, 0, 40, 16));
        assertSame(first, stats.sectorAt(0, 40, 40, 16));
        assertSame(second, stats.sectorAt(-40, 0, 40, 16));
        assertSame(second, stats.sectorAt(-28, -28, 40, 16));
        assertNull(stats.sectorAt(0, 0, 40, 16));
        assertNull(stats.sectorAt(49, 0, 40, 16));
    }

    @Test
    public void onlyRefundsOrFullyOffsetExpensesHaveDetailsButNoSectors() {
        ExpenseBreakdown stats = new ExpenseBreakdown(Arrays.asList(
                new Group("其它", 0, 900, 2), new Group("购物", -500, 500, 1)));
        assertEquals(2, stats.groups.size());
        assertEquals(-500, stats.netCents);
        assertEquals(0, stats.positiveCents);
        assertNull(stats.sectorAt(40, 0, 40, 16));
        ExpenseBreakdown empty = new ExpenseBreakdown(Collections.emptyList());
        assertEquals(0, empty.netCents);
        assertNull(empty.sectorAt(40, 0, 40, 16));
    }

    @Test
    public void localMonthRangeCoversLeapDayAndRollsThroughNewYear() {
        long february = midnight(2024, Calendar.FEBRUARY);
        long march = midnight(2024, Calendar.MARCH);
        assertArrayEquals(new long[]{february, march}, TransactionStore.monthRange(march - 1));
        assertArrayEquals(new long[]{march, midnight(2024, Calendar.APRIL)}, TransactionStore.monthRange(march));
        long december = midnight(2026, Calendar.DECEMBER);
        long january = midnight(2027, Calendar.JANUARY);
        assertArrayEquals(new long[]{december, january}, TransactionStore.monthRange(december));
    }

    private static long midnight(int year, int month) {
        Calendar calendar = Calendar.getInstance();
        calendar.clear();
        calendar.set(year, month, 1);
        return calendar.getTimeInMillis();
    }
}
