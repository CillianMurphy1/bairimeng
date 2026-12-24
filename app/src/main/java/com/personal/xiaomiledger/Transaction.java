package com.personal.xiaomiledger;

final class Transaction {
    static final int CONFIRM_PENDING = 0;
    static final int CONFIRM_CONFIRMED = 1;
    static final int CONFIRM_IGNORED = 2;

    long id;
    String type;
    long amountCents;
    String sourceApp;
    String accountName;
    String targetAccountName;
    String category;
    String merchant;
    String note;
    String tags;
    String rawText;
    String notificationKey;
    long bookId;
    boolean reimbursement;
    long refundOriginalId;
    long occurredAt;
    long createdAt;
    long updatedAt;
    int confirmStatus = CONFIRM_CONFIRMED;
    String confirmTag = "";
    long confirmedAt = 0L;

    String displayTitle() {
        if ("adjustment".equals(type)) return "资产平账";
        if ("transfer".equals(type)) {
            if (!Purpose.clean(confirmTag).isEmpty()) return confirmTag;
            return Purpose.clean(category).isEmpty() || "转账".equals(category) ? "账户转账" : category;
        }
        return Purpose.of(this).label();
    }

    // 内存态快照：用于删除黄金账单后在「撤销」时原子恢复 gold_trades 与持仓
    long goldTradeId = 0L;
    long goldHoldingId = 0L;
    String goldDirection = "";
    double goldGrams = 0.0;
    double goldPrevAvgCost = 0.0;
    String goldDedupeKey = "";
    String goldMatchedSources = "";
    long goldPreferredLotId = 0L;
}
