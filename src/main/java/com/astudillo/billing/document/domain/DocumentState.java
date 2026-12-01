package com.astudillo.billing.document.domain;

public enum DocumentState {
    QUEUED, PROCESSING, RECEIVED, AUTHORIZED, REJECTED, REVIEW_REQUIRED, CANCELLED;

    public boolean terminal() { return this==AUTHORIZED || this==REJECTED || this==CANCELLED; }
}
