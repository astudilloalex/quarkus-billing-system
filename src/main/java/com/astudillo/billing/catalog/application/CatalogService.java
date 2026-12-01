package com.astudillo.billing.catalog.application;

import com.astudillo.billing.catalog.domain.*;
import com.astudillo.billing.shared.application.KeysetPage;
import com.astudillo.billing.shared.application.UseCaseFailure;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.*;
import java.util.List;
import java.util.UUID;

@ApplicationScoped
public class CatalogService {
    public static final ZoneId ECUADOR_MAINLAND = ZoneId.of("America/Guayaquil");
    private final CatalogRepository repository;
    private final Clock clock;

    public CatalogService(CatalogRepository repository, Clock clock) {
        this.repository = repository; this.clock = clock;
    }

    public LocalDate today() { return LocalDate.now(clock.withZone(ECUADOR_MAINLAND)); }

    public Uni<KeysetPage<CatalogEntry>> list(CatalogKind catalog, LocalDate effectiveOn, UUID cursor, int limit) {
        KeysetPage.validateLimit(limit);
        return repository.page(catalog, effectiveOn, cursor, limit+1).map(rows ->
                KeysetPage.from(rows, limit, CatalogEntry::id));
    }

    /** Same dated lookup serves both API discovery and issuance validation. */
    public Uni<CatalogEntry> requireFiscal(CatalogKind catalog, String parentCode, String code, LocalDate date, String field) {
        return repository.lookup(catalog, parentCode == null ? "" : parentCode, code, date)
                .map(result -> result.filter(entry -> !entry.applicationData()).orElseThrow(() ->
                    new UseCaseFailure(UseCaseFailure.Kind.VALIDATION, "CATALOG_CODE_INVALID",
                        "The supplied fiscal code is not documented for this family and date.",
                        List.of(new UseCaseFailure.FieldError(field, "Unknown or unavailable fiscal code.")))));
    }
}
