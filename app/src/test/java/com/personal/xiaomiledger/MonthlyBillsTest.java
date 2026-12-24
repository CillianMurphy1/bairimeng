package com.personal.xiaomiledger;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class MonthlyBillsTest {
    private final ZoneId zone = ZoneId.of("Asia/Shanghai");
    private final List<Transaction> charges = new ArrayList<>();

    private long at(String day) {
        return LocalDate.parse(day).atStartOfDay(zone).toInstant().toEpochMilli();
    }

    private Transaction charge(String day, long cents) {
        Transaction tx = new Transaction();
        tx.id = charges.size() + 1;
        tx.type = "expense";
        tx.category = "学习";
        tx.merchant = "月光云";
        tx.sourceApp = "微信支付";
        tx.amountCents = cents;
        tx.occurredAt = at(day);
        charges.add(tx);
        return tx;
    }

    private void monthly() {
        charge("2023-12-31", 1000).merchant = "月光云有限公司";
        charge("2024-02-29", 1020);
        charge("2024-01-31", 1000);
    }

    private List<MonthlyBills.Match> detect(String date) {
        return MonthlyBills.detect(charges, at(date), zone);
    }

    @Test public void monthEndsAndChangingYearKeepDueDateAndEvidence() {
        monthly();
        MonthlyBills.Match match = detect("2024-03-01").get(0);
        assertEquals(LocalDate.of(2024, 3, 31), match.next);
        assertEquals(1000, match.amount);
        assertFalse(match.paidThisMonth);
        assertEquals(2, match.charges.get(0).id);
        assertEquals(3, match.charges.size());
        assertTrue(detect("2024-04-01").isEmpty());
    }

    @Test public void noHighFrequencyBlindPendingOrGappedMerchants() {
        monthly();
        Transaction pending = charge("2024-03-30", 1000);
        pending.confirmStatus = Transaction.CONFIRM_PENDING;
        assertTrue(detect("2024-03-31").isEmpty());
        pending.confirmStatus = Transaction.CONFIRM_IGNORED;
        assertEquals(1, detect("2024-03-31").size());
        Transaction duplicate = charge("2024-02-25", 1000);
        assertTrue(detect("2024-03-31").isEmpty());
        duplicate.type = "transfer";
        assertEquals(1, detect("2024-03-31").size());
        charges.get(2).merchant = "";
        assertTrue(detect("2024-03-31").isEmpty());
        for (Transaction tx : charges) tx.merchant = "招商银行";
        assertTrue(detect("2024-03-31").isEmpty());
    }

    @Test public void linkedOrAmbiguousRefundSuppressesPattern() {
        monthly();
        Transaction refund = charge("2024-03-02", 1000);
        refund.type = "refund";
        assertTrue(detect("2024-03-03").isEmpty());
        refund.refundOriginalId = 2;
        refund.merchant = "";
        assertTrue(detect("2024-03-03").isEmpty());
        refund.refundOriginalId = 999;
        assertEquals(1, detect("2024-03-03").size());
    }

    @Test public void dateAndPriceNoiseAndFutureRecords() {
        monthly();
        Transaction next = charge("2024-03-24", 1000);
        assertEquals(1, detect("2024-03-23").size());
        assertTrue(detect("2024-03-24").isEmpty());
        next.occurredAt = at("2024-03-31");
        next.amountCents = 1200;
        assertTrue(detect("2024-03-31").isEmpty());
    }

    @Test public void budgetForecastOnlyCountsTrackedMonthlyChargesOnce() {
        monthly();
        TransactionStore.SpendingInsight s = new TransactionStore.SpendingInsight();
        s.thisMonthExpenseCents = 200;
        s.totalDaysInMonth = 31;
        s.elapsedDays = 2;
        MonthlyBills.Summary summary = new MonthlyBills.Summary();
        summary.add(detect("2024-03-02").get(0), false);
        assertEquals(3100, summary.forecast(s));
        summary = new MonthlyBills.Summary();
        summary.add(detect("2024-03-02").get(0), true);
        assertEquals(4100, summary.forecast(s));
        s.thisMonthExpenseCents = 1210;
        charge("2024-03-31", 1010);
        MonthlyBills.Match paid = detect("2024-03-31").get(0);
        assertTrue(paid.paidThisMonth);
        assertEquals(LocalDate.of(2024, 4, 30), paid.next);
        summary = new MonthlyBills.Summary();
        summary.add(paid, true);
        assertEquals(4110, summary.forecast(s));
        s.thisMonthExpenseCents = -400;
        assertEquals(-400, summary.forecast(s));
    }
}
