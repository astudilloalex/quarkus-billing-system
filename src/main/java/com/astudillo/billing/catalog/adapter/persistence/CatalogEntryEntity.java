package com.astudillo.billing.catalog.adapter.persistence;

import com.astudillo.billing.catalog.domain.*;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "catalog_entries", schema = "billing")
public class CatalogEntryEntity {
    @Id public UUID id;
    @Enumerated(EnumType.STRING) public CatalogKind catalog;
    @Column(name = "parent_code") public String parentCode;
    @Column(name = "tax_family") public String taxFamily;
    public String code;
    public String description;
    public BigDecimal percentage;
    public String classification;
    @Column(name = "effective_from") public LocalDate effectiveFrom;
    @Column(name = "effective_until") public LocalDate effectiveUntil;
    @Column(name = "source_url") public String sourceUrl;
    @Column(name = "source_revision") public String sourceRevision;
    @Column(name = "source_section") public String sourceSection;
    @Column(name = "application_data") public boolean applicationData;

    @Column(name = "rate_options") public String rateOptions;

    CatalogEntry toDomain() {
        return new CatalogEntry(id, catalog, parentCode, taxFamily, code, description, percentage,
                classification, effectiveFrom, effectiveUntil, sourceUrl, sourceRevision, sourceSection, applicationData, rateOptions);
    }
}
