package com.astudillo.billing.catalog.domain;

public enum CatalogKind {
    TAX_RATES("tax-rates"), WITHHOLDING_CODES("withholding-codes"), PAYMENT_METHODS("payment-methods"),
    IDENTIFICATION_TYPES("identification-types"), SUPPORTING_DOCUMENT_TYPES("supporting-document-types"),
    TRANSFER_REASONS("transfer-reasons"),
    FOREIGN_PAYMENT_COUNTRIES("foreign-payment-countries"), ISD_IMPORT_SUBHEADINGS("isd-import-subheadings");

    private final String route;
    CatalogKind(String route) { this.route = route; }
    public String route() { return route; }
}
