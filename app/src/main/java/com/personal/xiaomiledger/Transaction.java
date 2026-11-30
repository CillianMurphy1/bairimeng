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
}
