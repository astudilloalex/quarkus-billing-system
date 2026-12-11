package com.astudillo.billing.catalog.application;

import com.astudillo.billing.catalog.domain.*;
import io.smallrye.mutiny.Uni;
import java.time.LocalDate;
import java.util.*;

public interface CatalogRepository {
    Uni<Optional<CatalogEntry>> lookup(CatalogKind catalog, String parentCode, String code, LocalDate effectiveOn);
    Uni<List<CatalogEntry>> page(CatalogKind catalog, LocalDate effectiveOn, UUID cursor, int limit);
}
