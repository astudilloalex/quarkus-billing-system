package com.astudillo.billing.catalog.adapter.persistence;

import com.astudillo.billing.catalog.application.CatalogRepository;
import com.astudillo.billing.catalog.domain.*;
import com.astudillo.billing.shared.application.UseCaseFailure;
import io.quarkus.hibernate.reactive.panache.Panache;
import io.quarkus.hibernate.reactive.panache.PanacheRepositoryBase;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.LocalDate;
import java.util.*;

@ApplicationScoped
public class PanacheCatalogRepository implements PanacheRepositoryBase<CatalogEntryEntity, UUID>, CatalogRepository {
    private static final String ACTIVE = "catalog = ?1 and (effectiveFrom is null or effectiveFrom <= ?2) and (effectiveUntil is null or effectiveUntil >= ?2)";

    @Override
    public Uni<Optional<CatalogEntry>> lookup(CatalogKind catalog, String parentCode, String code, LocalDate on) {
        return Panache.withSession(() -> find(ACTIVE + " and parentCode = ?3 and code = ?4", catalog, on, parentCode, code)
            .range(0,1).list().map(rows -> {
                if (rows.size() > 1) throw new IllegalStateException("Overlapping fiscal catalog revisions.");
                return rows.stream().findFirst().map(CatalogEntryEntity::toDomain);
            }));
    }

    @Override
    public Uni<List<CatalogEntry>> page(CatalogKind catalog, LocalDate on, UUID cursor, int limit) {
        return Panache.withSession(() -> {
            if (cursor == null) return find(ACTIVE + " order by parentCode, code, id", catalog,on)
                    .range(0,limit-1).list().map(PanacheCatalogRepository::mapped);
            return find(ACTIVE + " and id = ?3", catalog,on,cursor).firstResult()
                .onItem().ifNull().failWith(() -> new UseCaseFailure(UseCaseFailure.Kind.MALFORMED,
                        "MALFORMED_REQUEST", "Cursor is not available for this catalog and date."))
                .chain(last -> find(ACTIVE + " and (parentCode > ?3 or (parentCode = ?3 and (code > ?4 or (code = ?4 and id > ?5)))) order by parentCode, code, id",
                        catalog,on,last.parentCode,last.code,last.id).range(0,limit-1).list()
                        .map(PanacheCatalogRepository::mapped));
        });
    }

    private static List<CatalogEntry> mapped(List<CatalogEntryEntity> rows) {
        return rows.stream().map(CatalogEntryEntity::toDomain).toList();
    }
}
