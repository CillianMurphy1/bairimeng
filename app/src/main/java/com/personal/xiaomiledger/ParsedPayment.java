package com.personal.xiaomiledger;

final class ParsedPayment {
    String type;
    long amountCents;
    String sourceApp;
    String sourcePackage;
    String merchant;
    String rawText;
    String notificationKey;
    long occurredAt;
    /** Transient hint inferred from PaymentContextStore or earlier matched bank record. */
    String inferredAccountHint;
    /** Transient wallet account ("微信零钱"/"支付宝余额") inferred ONLY from pre-payment preview screen. */
    String previewWalletAccount;
    /** Transient paired bank channel key when a wallet payment consumes a pending 0-amount bank alert. */
    String pairedBankChannel;
}
