package com.personal.xiaomiledger;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Calendar;
import java.util.LinkedHashSet;
import java.util.Set;

/** 六个本地自然月，最后一个月也是统计页选中的月份。 */
final class ExpenseTrend {
    interface Query {
        ExpenseBreakdown between(long start, long end);
    }

    static final class Month {
        final long start, end;
        final int year, number;
        final ExpenseBreakdown breakdown;

        Month(Calendar date, long[] range, ExpenseBreakdown breakdown) {
            start = range[0];
            end = range[1];
            year = date.get(Calendar.YEAR);
            number = date.get(Calendar.MONTH) + 1;
            this.breakdown = breakdown;
        }

        String label() {
            return year + "年" + number + "月";
        }
    }

    final Month[] months = new Month[6];
    final Set<String> categories = new LinkedHashSet<>();

    ExpenseTrend(long selectedMonth, ExpenseTrend previous, Query query) {
        Calendar date = Calendar.getInstance();
        date.setTimeInMillis(selectedMonth);
        date.set(Calendar.DAY_OF_MONTH, 1);
        // 先列出所选月的分类，其次为仅在历史月份出现的分类。
        for (int i = months.length - 1; i >= 0; i--) {
            long[] range = TransactionStore.monthRange(date.getTimeInMillis());
            Month cached = previous == null ? null : previous.find(range);
            months[i] = cached != null ? cached : new Month(date, range, query.between(range[0], range[1]));
            for (ExpenseBreakdown.Group group : months[i].breakdown.groups) categories.add(group.name);
            date.add(Calendar.MONTH, -1);
        }
    }

    private Month find(long[] range) {
        for (Month month : months) {
            if (month.start == range[0] && month.end == range[1]) return month;
        }
        return null;
    }

    Month selected() {
        return months[months.length - 1];
    }

    static final class Series {
        // null 表示没有账单，净额为零但有流水的月份仍可点开。
        final ExpenseBreakdown.Group[] values;
        final long averageCents;
        final int completedCount;
        final long high, low;

        Series(ExpenseTrend trend, String category, long now) {
            values = new ExpenseBreakdown.Group[trend.months.length];
            long max = 0, min = 0;
            int count = 0;
            BigDecimal total = BigDecimal.ZERO;
            for (int i = 0; i < values.length; i++) {
                Month month = trend.months[i];
                ExpenseBreakdown.Group value = month.breakdown.forCategory(category);
                values[i] = value;
                if (value != null) {
                    max = Math.max(max, value.netCents);
                    min = Math.min(min, value.netCents);
                }
                // 从当前筛选的第一笔记录开始，之后的空月按零计入，排除未结束月份。
                if (month.end > now || (count == 0 && value == null)) continue;
                if (value != null) total = total.add(BigDecimal.valueOf(value.netCents));
                count++;
            }
            high = max;
            low = min;
            completedCount = count;
            averageCents = count == 0 ? 0 : total.divide(BigDecimal.valueOf(count), 0, RoundingMode.HALF_UP).longValueExact();
        }
    }
}
