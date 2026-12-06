package com.astudillo.billing.withholding.application;

import com.astudillo.billing.catalog.application.CatalogService;
import com.astudillo.billing.catalog.domain.CatalogKind;
import com.astudillo.billing.fiscal.application.*;
import com.astudillo.billing.fiscal.domain.*;
import com.astudillo.billing.issuance.application.IssuanceValidation;
import com.astudillo.billing.issuance.domain.IssuanceCommand;
import com.astudillo.billing.location.domain.EmissionSite;
import com.astudillo.billing.issuer.domain.Issuer;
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
    private final WithholdingRows rows;
    private final CatalogService catalogs;
    public WithholdingValidation(SalesValidation sales,WithholdingRows rows,CatalogService catalogs){
        this.sales=sales;this.rows=rows;this.catalogs=catalogs;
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
        String recipient=party.optionalCode("incomeRecipientKind","INDIVIDUAL|ENTITY|TRUST",10);
        if (recipient != null && ((identification.equals("05") || "01".equals(subject)) && !recipient.equals("INDIVIDUAL")
                || "02".equals(subject) && recipient.equals("INDIVIDUAL")))
            throw party.invalid("incomeRecipientKind","Recipient kind conflicts with identification.");
        return sales.party(party,DocumentType.WITHHOLDING_CERTIFICATE,FiscalIdentification.Party.WITHHELD_PARTY,command.issueDate(),"subjectTypeCode","incomeRecipientKind")
                .chain(withheld->sources(input,command.issueDate(),site.issuer(),recipient,withheld.identification().number(),YearMonth.parse(period)).map(sources->{
                    var amount=sources.stream().map(Source::withheld).reduce(new BigDecimal("0.00"),BigDecimal::add);
                    SalesValidation.moneyWidth(amount,"totalWithheld");
                    return values("withheldParty",withheld.snapshot(),"subjectTypeCode",subject,"incomeRecipientKind",recipient,"fiscalPeriod",period,"relatedParty",related,
                            "supportingDocuments",sources.stream().map(Source::snapshot).toList(),"totalWithheld",amount,
                            "additionalFields",SalesValidation.additional(input,SalesValidation.contacts(withheld,true)));
                }));
    }

    private Uni<List<Source>> sources(FiscalFields input,LocalDate withholdingDate,Issuer issuer,String recipient,String partyId,YearMonth period){
        var seen=new HashSet<String>();var result=new ArrayList<Source>();Uni<Void> work=Uni.createFrom().voidItem();
        for(var field:input.objects("supportingDocuments",1,100)){
            String type=field.code("typeCode","[0-9]{2,3}",3);
            String number=field.code("number","[0-9]{3}-[0-9]{3}-[0-9]{9}",17);
            if(!seen.add(type+":"+number))throw field.invalid("number","Duplicate source document type and number.");
            work=work.chain(()->source(field,type,number,withholdingDate,issuer,recipient,partyId,period).invoke(result::add).replaceWithVoid());
        }
        return work.map(ignored->List.copyOf(result));
    }

    private Uni<Source> source(FiscalFields field,String type,String number,LocalDate withholdingDate,Issuer issuer,String recipient,String partyId,YearMonth period){
        field.only("supportCode","typeCode","number","issueDate","accountingDate","authorizationNumber","subtotal","total",
                "paymentLocationCode","paymentMethodCode","taxes","withholdings","paymentDate","creditDate","foreignPayment");
        String support=field.code("supportCode","[0-9]{2}",2);
        if (support.equals("10") != type.equals("19"))
            throw field.invalid("supportCode","Dividend support 10 requires source 19.");
        if (!ORDINARY_SUPPORT.contains(support) && !Set.of("10","14").contains(support))
            throw field.invalid("supportCode","Unsupported ATS support classification.");
        if (!ORDINARY_SOURCE_TYPES.contains(type) && !Set.of("15","19").contains(type))
            throw field.invalid("typeCode","Unsupported source document profile.");
        if (type.equals("15") && !Set.of("02","04","07").contains(support))
            throw field.invalid("supportCode","Foreign source 15 requires support 02, 04 or 07.");
        if(number.endsWith("-000000000"))throw field.invalid("number","The referenced sequence must be positive.");
        LocalDate date=field.date("issueDate");
        if (support.equals("14") && date.isBefore(LocalDate.of(2018,1,1)))
            throw field.invalid("supportCode","Transport support 14 starts in 2018.");
        if(date.isBefore(LocalDate.of(2000,1,1))||date.isAfter(withholdingDate))throw field.invalid("issueDate","The source date is outside the supported ATS period.");
        LocalDate accounting=field.present("accountingDate")?field.date("accountingDate"):null;
        if(accounting!=null&&(accounting.isBefore(date)||accounting.isAfter(withholdingDate)))
            throw field.invalid("accountingDate","The accounting date must be between source and withholding dates.");
        String authorization=field.optionalCode("authorizationNumber","([0-9]{10}|[0-9]{37}|[0-9]{49})",49);
        String location=field.code("paymentLocationCode","[0-9]{2}",2);
        var foreign = ForeignPayment.read(field,location);
        if (type.equals("15") && foreign == null) throw field.invalid("paymentLocationCode","Foreign source 15 requires payment location 02.");
        LocalDate payment = eventDate(field,"paymentDate",date,withholdingDate);
        LocalDate credit = eventDate(field,"creditDate",date,withholdingDate);
        var context = new WithholdingRows.Context(issuer,recipient,partyId,type,support,foreign,date,withholdingDate,payment,credit,period);
        String method=field.code("paymentMethodCode","[0-9]{2}",2);
        var subtotal=field.money("subtotal");var total=field.money("total");
        var country = foreign == null ? Uni.createFrom().voidItem() : catalogs.requireFiscal(CatalogKind.FOREIGN_PAYMENT_COUNTRIES,
                foreign.regime(),foreign.country(),withholdingDate,field.object("foreignPayment").field("countryCode")).replaceWithVoid();
        return country.chain(()->catalogs.requireFiscal(CatalogKind.SUPPORTING_DOCUMENT_TYPES,"",type,date,field.field("typeCode")))
                .chain(()->catalogs.requireFiscal(CatalogKind.PAYMENT_METHODS,"",method,date,field.field("paymentMethodCode")))
                .chain(()->sales.taxes(field,"taxes",date,20)).chain(taxInputs->{
                    var taxes=validated(()->ExactAmounts.supportingTaxes(taxInputs,subtotal,field.path()));
                    var taxAmount=taxes.stream().map(ExactAmounts.TaxSummary::amount).reduce(new BigDecimal("0.00"),BigDecimal::add);
                    validated(()->{ExactAmounts.compareMoney(subtotal.add(taxAmount),total,field.field("total"));return true;});
                    return rows.resolve(field,context,subtotal,taxAmount,total).map(withheld->new Source(values("supportCode",support,"typeCode",type,"number",number,"issueDate",date.toString(),
                                "accountingDate",accounting==null?null:accounting.toString(),"authorizationNumber",authorization,
                                "paymentDate",payment==null?null:payment.toString(),"creditDate",credit==null?null:credit.toString(),
                                "foreignPayment",foreign==null?null:foreign.snapshot(),"subtotal",subtotal,"total",total,"paymentLocationCode",location,"paymentMethodCode",method,
                                "taxes",SalesValidation.taxSnapshots(taxes),
                                "withholdings",withheld.rows(),"totalWithheld",withheld.total()),withheld.total()));
                });
    }

    private static LocalDate eventDate(FiscalFields source, String key, LocalDate issued, LocalDate certificate) {
        if (!source.present(key)) return null;
        var date = source.date(key);
        if (date.isBefore(issued) || date.isAfter(certificate))
            throw source.invalid(key, "The event must fall between the source and certificate dates.");
        return date;
    }
}
