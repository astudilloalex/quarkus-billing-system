package com.astudillo.billing.shared.domain;

public enum SriEnvironment {
    TEST("1"), PRODUCTION("2");

    private final String code;
    SriEnvironment(String code) { this.code = code; }
    public String code() { return code; }
}
