package com.astudillo.billing.catalog.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record CatalogEntry(UUID id, CatalogKind catalog, String parentCode, String taxFamily, String code,
                           String description, BigDecimal percentage, String classification,
                           LocalDate effectiveFrom, LocalDate effectiveUntil, String sourceUrl,
                           String sourceRevision, String sourceSection, boolean applicationData, String rateOptions) {
}
