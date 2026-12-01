package com.astudillo.billing.document.domain;

import com.astudillo.billing.numbering.domain.*;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

public record DocumentIdentity(UUID id, FiscalSeries series, LocalDate issueDate, String sequence,
                               String accessKey, String numericCode, String schemaVersion) {
    public DocumentIdentity {
        Objects.requireNonNull(id); Objects.requireNonNull(series); Objects.requireNonNull(issueDate);
        if(sequence==null || !sequence.matches("[0-9]{9}") || schemaVersion==null || schemaVersion.isBlank())
            throw new IllegalArgumentException("Invalid fiscal identity.");
        String expected=AccessKey.generate(issueDate,series.documentType(),series.issuerTaxId(),series.environment(),
                series.establishmentCode(),series.emissionPointCode(),Integer.parseInt(sequence),numericCode);
        if(!expected.equals(accessKey)) throw new IllegalArgumentException("Access key does not match fiscal identity.");
    }
}
