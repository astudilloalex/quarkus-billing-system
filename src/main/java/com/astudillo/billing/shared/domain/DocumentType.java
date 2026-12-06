package com.astudillo.billing.shared.domain;

public enum DocumentType {
    INVOICE("01"), PURCHASE_SETTLEMENT("03"), CREDIT_NOTE("04"), DEBIT_NOTE("05"), DISPATCH_GUIDE("06"), WITHHOLDING_CERTIFICATE("07");

    private final String code;
    DocumentType(String code) { this.code=code; }
    public String code() { return code; }
}
