package com.personal.xiaomiledger;

final class InvestmentHolding {
    long id;
    String assetType;
    String code;
    String name;
    double quantity;
    double avgCost;
    double feeRate;
    double lastPrice;
    double dailyChangePct;
    String priceDate;
    long updatedAt;

    long costCents() {
        return Math.round(quantity * avgCost * 100.0);
    }

    boolean isYuebao() {
        return "yuebao".equals(assetType);
    }

    long estimatedDailyYieldCents(long principalCents) {
        if (principalCents <= 0 || !Double.isFinite(lastPrice) || lastPrice <= 0) {
            return 0L;
        }
        return Math.round((principalCents / 10000.0) * lastPrice);
    }

    long grossValueCents() {
        if (isYuebao()) {
            return Math.round(quantity * 100.0);
        }
        return Math.round(quantity * lastPrice * 100.0);
    }

    long netValueCents() {
        return Math.round(quantity * lastPrice * (1.0 - feeRate) * 100.0);
    }

    long profitCents() {
        return grossValueCents() - costCents();
    }

    double profitPct() {
        long c = costCents();
        return c > 0 ? (profitCents() * 100.0 / c) : 0.0;
    }
}
