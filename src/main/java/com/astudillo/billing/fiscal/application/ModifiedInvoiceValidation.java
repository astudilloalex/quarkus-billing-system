package com.astudillo.billing.fiscal.application;

import com.astudillo.billing.catalog.application.CatalogService;
import com.astudillo.billing.catalog.domain.CatalogKind;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.LocalDate;
import java.util.Map;
import static com.astudillo.billing.fiscal.application.FiscalFields.values;

/** A reference is external fiscal data, never a requirement for a local invoice row. */
@ApplicationScoped
public class ModifiedInvoiceValidation {
    private final CatalogService catalogs;
    public ModifiedInvoiceValidation(CatalogService catalogs){this.catalogs=catalogs;}
    public record Reference(String typeCode,String number,LocalDate issueDate){
        public Map<String,Object> snapshot(){return values("typeCode",typeCode,"number",number,"issueDate",issueDate.toString());}
    }
    public Uni<Reference> reference(FiscalFields fields,LocalDate adjustmentDate){
        fields.only("typeCode","number","issueDate");
        String type=fields.code("typeCode","[0-9]{2}",2);
        if(!type.equals("01"))throw fields.invalid("typeCode","This adjustment profile supports a referenced invoice (01) only.");
        String number=fields.code("number","[0-9]{3}-[0-9]{3}-[0-9]{9}",17);
        if(number.endsWith("-000000000"))throw fields.invalid("number","The referenced sequence must be positive.");
        var date=fields.date("issueDate");
        if(date.isAfter(adjustmentDate))throw fields.invalid("issueDate","The referenced invoice cannot postdate its adjustment.");
        return catalogs.requireFiscal(CatalogKind.SUPPORTING_DOCUMENT_TYPES,"",type,date,fields.field("typeCode"))
                .map(entry->new Reference(type,number,date));
    }
}
