package com.astudillo.billing.issuer.domain;

import com.astudillo.billing.shared.domain.FieldViolation;
import com.astudillo.billing.shared.domain.RecordStatus;
import com.astudillo.billing.shared.domain.SriEnvironment;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record Issuer(UUID id, UUID tenantId, String taxId, String legalName, String tradeName,
                     String headOfficeAddress, boolean accountingRequired, String specialTaxpayerNumber,
                     String withholdingAgentCode, boolean rimpeTaxpayer, SriEnvironment environment,
                     RecordStatus status, Instant createdAt, Instant updatedAt, boolean isdWithholdingAgent) {
    public Issuer(UUID id, UUID tenantId, String taxId, String legalName, String tradeName,
                  String headOfficeAddress, boolean accountingRequired, String specialTaxpayerNumber,
                  String withholdingAgentCode, boolean rimpeTaxpayer, SriEnvironment environment,
                  RecordStatus status, Instant createdAt, Instant updatedAt) {
        this(id, tenantId, taxId, legalName, tradeName, headOfficeAddress, accountingRequired,
                specialTaxpayerNumber, withholdingAgentCode, rimpeTaxpayer, environment, status,
                createdAt, updatedAt, false);
    }

    public Issuer {
        Objects.requireNonNull(id);
        Objects.requireNonNull(tenantId);
        Objects.requireNonNull(environment);
        Objects.requireNonNull(status);
        Objects.requireNonNull(createdAt);
        Objects.requireNonNull(updatedAt);
        if (taxId == null || !taxId.matches("[0-9]{13}")) {
            throw new FieldViolation("taxId", "Tax ID must contain exactly 13 ASCII digits.");
        }
        required("legalName", legalName);
        required("headOfficeAddress", headOfficeAddress);
        max("legalName", legalName, 300);
        max("tradeName", tradeName, 300);
        max("specialTaxpayerNumber", specialTaxpayerNumber, 20);
        max("withholdingAgentCode", withholdingAgentCode, 5);
    }

    private static void required(String field, String value) {
        if (value == null || value.isBlank()) throw new FieldViolation(field, "A nonblank value is required.");
    }

    private static void max(String field, String value, int max) {
        if (value != null && value.codePointCount(0, value.length()) > max)
            throw new FieldViolation(field, "Value must contain at most " + max + " characters.");
    }
}
