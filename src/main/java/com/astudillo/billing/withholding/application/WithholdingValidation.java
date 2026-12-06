package com.astudillo.billing.withholding.application;

import com.astudillo.billing.catalog.application.CatalogService;
import com.astudillo.billing.catalog.domain.CatalogKind;
import com.astudillo.billing.fiscal.application.*;
import com.astudillo.billing.fiscal.domain.*;
import com.astudillo.billing.issuance.application.IssuanceValidation;
import com.astudillo.billing.issuance.domain.IssuanceCommand;
import com.astudillo.billing.location.domain.EmissionSite;
import com.astudillo.billing.shared.domain.DocumentType;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static com.astudillo.billing.fiscal.application.FiscalFields.values;
import static com.astudillo.billing.fiscal.application.FiscalValidation.validated;

@ApplicationScoped
public class WithholdingValidation implements IssuanceValidation {
    // ATS table 5 ordinary goods/services, fixed assets and inventory;
    // other support codes may require additional conditional document blocks.
    private static final Set<String> ORDINARY_SUPPORT=Set.of("01","02","03","04","06","07");
    private static final Set<String> ORDINARY_SOURCE_TYPES=Set.of("01","03");
    private final SalesValidation sales;
    private final FiscalValidation fiscal;
    private final CatalogService catalogs;
    public WithholdingValidation(SalesValidation sales,FiscalValidation fiscal,CatalogService catalogs){
        this.sales=sales;this.fiscal=fiscal;this.catalogs=catalogs;
    }
    private record Source(Map<String,Object> snapshot,BigDecimal withheld){}

    @Override public Uni<Map<String,Object>> validate(IssuanceCommand command,EmissionSite site){
        if(command.documentType()!=DocumentType.WITHHOLDING_CERTIFICATE)throw new IllegalArgumentException("A withholding certificate command is required.");
        var input=new FiscalFields(command.businessData()).only("withheldParty","fiscalPeriod","relatedParty","supportingDocuments","additionalFields");
        String period=input.code("fiscalPeriod","[0-9]{4}-(0[1-9]|1[0-2])",7);
        if(YearMonth.parse(period).getYear()<1)throw input.invalid("fiscalPeriod","A valid fiscal year and month are required.");
        boolean related=input.bool("relatedParty",false);var party=input.object("withheldParty");
        String identification=party.code("identificationTypeCode","[0-9]{2}",2);
        String subject=party.optionalCode("subjectTypeCode","0[12]",2);
        if(identification.equals("08")&&subject==null)throw party.invalid("subjectTypeCode","Foreign identification requires ATS subject type 01 or 02.");
        if(!identification.equals("08")&&subject!=null)throw party.invalid("subjectTypeCode","Subject type is supplied only for foreign identification (08).");
        return sales.party(party,DocumentType.WITHHOLDING_CERTIFICATE,FiscalIdentification.Party.WITHHELD_PARTY,command.issueDate(),"subjectTypeCode")
                .chain(withheld->sources(input,command.issueDate()).map(sources->{
                    var amount=sources.stream().map(Source::withheld).reduce(new BigDecimal("0.00"),BigDecimal::add);
                    SalesValidation.moneyWidth(amount,"totalWithheld");
                    return values("withheldParty",withheld.snapshot(),"subjectTypeCode",subject,"fiscalPeriod",period,"relatedParty",related,
                            "supportingDocuments",sources.stream().map(Source::snapshot).toList(),"totalWithheld",amount,
                            "additionalFields",SalesValidation.additional(input,SalesValidation.contacts(withheld,true)));
                }));
    }

    private Uni<List<Source>> sources(FiscalFields input,LocalDate withholdingDate){
        var seen=new HashSet<String>();var result=new ArrayList<Source>();Uni<Void> work=Uni.createFrom().voidItem();
        for(var field:input.objects("supportingDocuments",1,100)){
            String type=field.code("typeCode","[0-9]{2,3}",3);
            String number=field.code("number","[0-9]{3}-[0-9]{3}-[0-9]{9}",17);
            if(!seen.add(type+":"+number))throw field.invalid("number","Duplicate source document type and number.");
            work=work.chain(()->source(field,type,number,withholdingDate).invoke(result::add).replaceWithVoid());
        }
        return work.map(ignored->List.copyOf(result));
    }

    private Uni<Source> source(FiscalFields field,String type,String number,LocalDate withholdingDate){
        field.only("supportCode","typeCode","number","issueDate","accountingDate","authorizationNumber","subtotal","total",
                "paymentLocationCode","paymentMethodCode","taxes","withholdings");
        String support=field.code("supportCode","[0-9]{2}",2);
        if(!ORDINARY_SUPPORT.contains(support))throw field.invalid("supportCode","This ATS support classification requires an unsupported conditional profile.");
        if(!ORDINARY_SOURCE_TYPES.contains(type))throw field.invalid("typeCode","This profile supports ordinary invoice or purchase-settlement source documents.");
        if(number.endsWith("-000000000"))throw field.invalid("number","The referenced sequence must be positive.");
        LocalDate date=field.date("issueDate");
        if(date.isBefore(LocalDate.of(2000,1,1))||date.isAfter(withholdingDate))throw field.invalid("issueDate","The source date is outside the supported ATS period.");
        LocalDate accounting=field.present("accountingDate")?field.date("accountingDate"):null;
        if(accounting!=null&&(accounting.isBefore(date)||accounting.isAfter(withholdingDate)))
            throw field.invalid("accountingDate","The accounting date must be between source and withholding dates.");
        String authorization=field.optionalCode("authorizationNumber","([0-9]{10}|[0-9]{37}|[0-9]{49})",49);
        String location=field.code("paymentLocationCode","[0-9]{2}",2);
        if(!location.equals("01"))throw field.invalid("paymentLocationCode","Nonresident payment requires an unsupported foreign-payment profile.");
        String method=field.code("paymentMethodCode","[0-9]{2}",2);
        var subtotal=field.money("subtotal");var total=field.money("total");
        return catalogs.requireFiscal(CatalogKind.SUPPORTING_DOCUMENT_TYPES,"",type,date,field.field("typeCode"))
                .chain(()->catalogs.requireFiscal(CatalogKind.PAYMENT_METHODS,"",method,date,field.field("paymentMethodCode")))
                .chain(()->sales.taxes(field,"taxes",date,20)).chain(taxInputs->{
                    var taxes=validated(()->ExactAmounts.supportingTaxes(taxInputs,subtotal,field.path()));
                    var taxAmount=taxes.stream().map(ExactAmounts.TaxSummary::amount).reduce(new BigDecimal("0.00"),BigDecimal::add);
                    validated(()->{ExactAmounts.compareMoney(subtotal.add(taxAmount),total,field.field("total"));return true;});
                    return withholdingInputs(field,withholdingDate).map(inputs->{
                        var withheld=validated(()->ExactAmounts.withholding(inputs,field.field("withholdings")));
                        var bases=withheld.withholdings().stream().map(ExactAmounts.TaxSummary::taxableBase).reduce(new BigDecimal("0.00"),BigDecimal::add);
                        if(bases.compareTo(taxAmount)>0)throw field.invalid("withholdings","VAT withholding bases cannot exceed the source VAT amount.");
                        return new Source(values("supportCode",support,"typeCode",type,"number",number,"issueDate",date.toString(),
                                "accountingDate",accounting==null?null:accounting.toString(),"authorizationNumber",authorization,
                                "subtotal",subtotal,"total",total,"paymentLocationCode",location,"paymentMethodCode",method,
                                "taxes",SalesValidation.taxSnapshots(taxes),
                                "withholdings",withheld.withholdings().stream().map(row->values(
                                        "taxTypeCode",row.familyCode(),"withholdingCode",row.rateCode(),"taxableBase",row.taxableBase(),
                                        "rate",row.rate(),"amount",row.amount())).toList(),
                                "totalWithheld",withheld.totalWithheld()),withheld.totalWithheld());
                    });
                });
    }

    private Uni<List<ExactAmounts.WithholdingInput>> withholdingInputs(FiscalFields source,LocalDate date){
        var seen=new HashSet<String>();var result=new ArrayList<ExactAmounts.WithholdingInput>();
        Uni<Void> work=Uni.createFrom().voidItem();
        for(var field:source.objects("withholdings",1,100)){
            field.only("taxTypeCode","withholdingCode","taxableBase","rate","amount");
            String type=field.code("taxTypeCode","[0-9]",1),code=field.code("withholdingCode","[0-9A-Z]{1,5}",5);
            if(!type.equals("2"))throw field.invalid("taxTypeCode","Only documented fixed VAT withholding is supported by this profile.");
            if(!seen.add(type+":"+code))throw field.invalid("withholdingCode","Duplicate withholding classification within the source.");
            var base=field.money("taxableBase");var amount=field.money("amount");var rate=field.decimal("rate",2,3,false);
            work=work.chain(()->fiscal.rate(CatalogKind.WITHHOLDING_CODES,type,code,date,field.field("withholdingCode"))
                    .invoke(definition->result.add(new ExactAmounts.WithholdingInput(definition,base,rate,amount))).replaceWithVoid());
        }
        return work.map(ignored->List.copyOf(result));
    }
}
