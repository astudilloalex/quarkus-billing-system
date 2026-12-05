package com.astudillo.billing.xml.application;

/** Safe failure classification: do not put rejected fiscal values or parser exception text in this exception. */
public final class FiscalXmlFailure extends RuntimeException {
    public enum Kind { INVALID_XML, INVALID_WIRE_DATA, UNSUPPORTED_CONTRACT, CONTRACT_UNAVAILABLE, PROVIDER_CONFIGURATION }

    private final Kind kind;

    public FiscalXmlFailure(Kind kind,String safeDetail) {
        super(safeDetail);this.kind=kind;
    }

    public Kind kind() {return kind;}
}
