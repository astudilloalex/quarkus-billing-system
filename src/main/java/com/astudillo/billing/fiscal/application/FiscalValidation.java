package com.astudillo.billing.fiscal.application;

import com.astudillo.billing.catalog.application.CatalogService;
import com.astudillo.billing.catalog.domain.CatalogKind;
import com.astudillo.billing.fiscal.domain.*;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Supplier;

@ApplicationScoped
public class FiscalValidation {
    private final CatalogService catalogs;
    public FiscalValidation(CatalogService catalogs) { this.catalogs=catalogs; }

    public Uni<FiscalIdentification.Identification> identification(String code,String number,DocumentType type,
            FiscalIdentification.Party party,LocalDate date,String field) {
        return catalogs.requireFiscal(CatalogKind.IDENTIFICATION_TYPES,"",code,date,field+".identificationTypeCode")
                .map(entry->validated(()->FiscalIdentification.validate(code,number,type,party,field)));
    }

    public Uni<ExactAmounts.Rate> rate(CatalogKind kind,String family,String code,LocalDate date,String field) {
        if(kind!=CatalogKind.TAX_RATES && kind!=CatalogKind.WITHHOLDING_CODES)
            throw new IllegalArgumentException("A rate catalog is required.");
        return catalogs.requireFiscal(kind,family,code,date,field).map(entry->
                new ExactAmounts.Rate(entry.parentCode(),entry.code(),entry.percentage(),entry.classification()));
    }

    public static <T> T validated(Supplier<T> work) {
        try { return work.get(); }
        catch(FieldViolation e) {
            throw new UseCaseFailure(UseCaseFailure.Kind.VALIDATION,"FISCAL_VALIDATION_FAILED",
                    "The fiscal data is invalid.",List.of(new UseCaseFailure.FieldError(e.field(),e.getMessage())));
        }
    }
}
