package com.personal.xiaomiledger;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Read-only hints. Neither a prediction nor a user's confirmation creates a transaction. */
final class MonthlyBills {
    private MonthlyBills() {}

    static final class Summary {
        final List<Match> visible = new ArrayList<>();
        final List<Match> hidden = new ArrayList<>();
        long paid;
        long upcoming;
        int tracked;

        void add(Match match, boolean confirmed) {
            visible.add(match);
            if (!confirmed) return;
            tracked++;
            if (match.paidThisMonth) paid += match.charges.get(0).amountCents;
            else upcoming += match.amount;
        }

        long forecast(TransactionStore.SpendingInsight insight) {
            long variable = Math.max(0, insight.thisMonthExpenseCents - paid);
            int remaining = insight.totalDaysInMonth - insight.elapsedDays;
            return insight.thisMonthExpenseCents + upcoming
                    + Math.round(variable * (double) remaining / insight.elapsedDays);
        }
    }

    static final class Match {
        final String key;
        final String merchant;
        final List<Transaction> charges; // newest first
        final LocalDate next;
        final long amount;
        final boolean paidThisMonth;

        Match(String key, List<Transaction> charges, LocalDate next, long amount, boolean paid) {
            this.key = key;
            this.charges = Collections.unmodifiableList(charges);
            this.merchant = charges.get(0).merchant.trim();
            this.next = next;
            this.amount = amount;
            this.paidThisMonth = paid;
        }
    }

    static List<Match> load(TransactionStore store, long now) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate start = date(now, zone).withDayOfMonth(1).minusMonths(3);
        return detect(store.monthlyBillHistory(start.atStartOfDay(zone).toInstant().toEpochMilli(), now + 1), now, zone);
    }

    private static LocalDate date(long millis, ZoneId zone) {
        return Instant.ofEpochMilli(millis).atZone(zone).toLocalDate();
    }

    static List<Match> detect(List<Transaction> history, long now, ZoneId zone) {
        YearMonth current = YearMonth.from(date(now, zone));
        Map<String, Map<YearMonth, List<Transaction>>> merchants = new HashMap<>();
        Set<Long> refunded = new HashSet<>();
        Set<String> ambiguousRefunds = new HashSet<>();
        for (Transaction tx : history) {
            if (tx.occurredAt > now || tx.confirmStatus == Transaction.CONFIRM_IGNORED || tx.amountCents <= 0) continue;
            YearMonth month = YearMonth.from(date(tx.occurredAt, zone));
            if (month.isBefore(current.minusMonths(3))) continue;
            if ("refund".equals(tx.type) && tx.refundOriginalId > 0) {
                refunded.add(tx.refundOriginalId);
                continue;
            }
            if (!SmartPurposePredictor.hasExplicitMerchant(tx.merchant, tx.sourceApp)) continue;
            String key = TransactionStore.normalizeMerchantKey(tx.merchant, "");
            if (key.length() < 2 || key.equals(TransactionStore.normalizeMerchantKey(tx.sourceApp, ""))
                    || key.equals(TransactionStore.normalizeMerchantKey(tx.category, ""))
                    || "未知商户".equals(key) || "未填写".equals(key)) continue;
            if ("refund".equals(tx.type)) {
                // Without a link we cannot tell which month's charge was reversed.
                ambiguousRefunds.add(key);
            } else if ("expense".equals(tx.type)) {
                merchants.computeIfAbsent(key, k -> new HashMap<>())
                        .computeIfAbsent(month, m -> new ArrayList<>()).add(tx);
            }
        }
        List<Match> result = new ArrayList<>();
        for (Map.Entry<String, Map<YearMonth, List<Transaction>>> merchant : merchants.entrySet()) {
            String key = merchant.getKey();
            if (ambiguousRefunds.contains(key)) continue;
            Map<YearMonth, List<Transaction>> months = merchant.getValue();
            boolean paid = months.containsKey(current);
            List<Transaction> charges = new ArrayList<>();
            for (int i = paid ? 0 : 1; i <= 3; i++) {
                List<Transaction> bills = months.get(current.minusMonths(i));
                // A duplicate, a pending charge or a refund interrupts the series.
                if (bills == null || bills.size() != 1) break;
                Transaction tx = bills.get(0);
                if (refunded.contains(tx.id) || tx.confirmStatus != Transaction.CONFIRM_CONFIRMED) break;
                charges.add(tx);
            }
            if (charges.size() < 3) continue;

            List<Long> prices = new ArrayList<>();
            List<Integer> days = new ArrayList<>();
            boolean monthEnd = true;
            for (Transaction tx : charges) {
                LocalDate day = date(tx.occurredAt, zone);
                monthEnd &= day.getDayOfMonth() == day.lengthOfMonth();
                days.add(day.getDayOfMonth());
                prices.add(tx.amountCents);
            }
            Collections.sort(prices);
            Collections.sort(days);
            long typical = prices.get(prices.size() / 2);
            if (prices.get(prices.size() - 1) - prices.get(0) > typical / 20) continue;
            if (!monthEnd && days.get(days.size() - 1) - days.get(0) > 3) continue;
            YearMonth due = paid ? current.plusMonths(1) : current;
            int day = monthEnd ? due.lengthOfMonth() : Math.min(due.lengthOfMonth(), days.get(days.size() / 2));
            result.add(new Match(key, charges, due.atDay(day), typical, paid));
        }
        result.sort(Comparator.comparing((Match item) -> item.next).thenComparing(item -> item.key));
        return result;
    }
}
