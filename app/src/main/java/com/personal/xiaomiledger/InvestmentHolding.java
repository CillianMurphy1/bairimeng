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

    long grossValueCents() {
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
