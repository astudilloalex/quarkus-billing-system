package com.astudillo.billing.dispatchguide.application;

import com.astudillo.billing.catalog.application.CatalogService;
import com.astudillo.billing.catalog.domain.CatalogKind;
import com.astudillo.billing.fiscal.application.*;
import com.astudillo.billing.fiscal.domain.FiscalIdentification;
import com.astudillo.billing.issuance.application.IssuanceValidation;
import com.astudillo.billing.issuance.domain.IssuanceCommand;
import com.astudillo.billing.location.domain.EmissionSite;
import com.astudillo.billing.numbering.domain.AccessKey;
import com.astudillo.billing.shared.domain.DocumentType;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static com.astudillo.billing.fiscal.application.FiscalFields.values;

@ApplicationScoped
public class DispatchGuideValidation implements IssuanceValidation {
    private final SalesValidation parties;
    private final CatalogService catalogs;
    public DispatchGuideValidation(SalesValidation parties,CatalogService catalogs){this.parties=parties;this.catalogs=catalogs;}

    @Override public Uni<Map<String,Object>> validate(IssuanceCommand command,EmissionSite site){
        if(command.documentType()!=DocumentType.DISPATCH_GUIDE)throw new IllegalArgumentException("A dispatch guide command is required.");
        var input=new FiscalFields(command.businessData()).only("departureAddress","carrier","vehiclePlate",
                "transportStartDate","transportEndDate","recipients","additionalFields");
        String departure=input.text("departureAddress",300);
        String plate=input.code("vehiclePlate","[A-Za-z0-9-]{1,20}",20);
        LocalDate start=input.date("transportStartDate"),end=input.date("transportEndDate");
        if(!command.issueDate().equals(start))throw input.invalid("transportStartDate","Transport start date must equal the issue date in this profile.");
        if(end.isBefore(start))throw input.invalid("transportEndDate","Transport end date cannot precede the start date.");
        return parties.party(input.object("carrier"),DocumentType.DISPATCH_GUIDE,FiscalIdentification.Party.CARRIER,command.issueDate())
                .chain(carrier->recipients(input,start).map(recipients->values("departureAddress",departure,
                        "carrier",carrier.snapshot(),"vehiclePlate",plate,"transportStartDate",start.toString(),
                        "transportEndDate",end.toString(),"recipients",recipients,
                        "additionalFields",SalesValidation.additional(input,List.of()))));
    }

    private Uni<List<Map<String,Object>>> recipients(FiscalFields input,LocalDate date){
        var result=new ArrayList<Map<String,Object>>();Uni<Void> work=Uni.createFrom().voidItem();
        for(var field:input.objects("recipients",1,1000))work=work.chain(()->recipient(field,date).invoke(result::add).replaceWithVoid());
        return work.map(ignored->List.copyOf(result));
    }
    private Uni<Map<String,Object>> recipient(FiscalFields field,LocalDate date){
        String address=field.text("address",300),reason=field.text("transferReason",300);
        String route=field.optionalText("route",300),destination=field.optionalCode("destinationEstablishmentCode","[0-9]{3}",3);
        String customs=field.optionalText("customsDocument",20);
        var items=new ArrayList<Map<String,Object>>();
        for(var item:field.objects("items",1,1000)){
            item.only("productCode","auxiliaryCode","description","quantity","attributes");
            items.add(values("productCode",item.text("productCode",25),"auxiliaryCode",item.optionalText("auxiliaryCode",25),
                    "description",item.text("description",300),"quantity",item.decimal("quantity",6,12,true),
                    "attributes",SalesValidation.named(item,"attributes",3).stream().map(SalesValidation.Named::snapshot).toList()));
        }
        return parties.party(field,DocumentType.DISPATCH_GUIDE,FiscalIdentification.Party.RECIPIENT,date,
                "transferReason","route","destinationEstablishmentCode","customsDocument","items","supportingDocument")
                .chain(party->{
                    var optional=field.optionalObject("supportingDocument");
                    Uni<Map<String,Object>> reference=optional.isPresent()?reference(optional.get(),date):Uni.createFrom().nullItem();
                    return reference.map(ref->values("identificationTypeCode",party.identification().typeCode(),
                            "identificationNumber",party.identification().number(),"legalName",party.legalName(),"address",address,
                            "email",party.email(),"phone",party.phone(),"transferReason",reason,"route",route,
                            "destinationEstablishmentCode",destination,"customsDocument",customs,"supportingDocument",ref,
                            "items",List.copyOf(items)));
                });
    }

    private Uni<Map<String,Object>> reference(FiscalFields field,LocalDate transportStart){
        field.only("typeCode","number","issueDate","authorizationNumber");
        String type=field.code("typeCode","[0-9]{2}",2);
        if(!Set.of("01","03").contains(type))throw field.invalid("typeCode","This guide profile supports invoice or purchase-settlement references.");
        String number=field.code("number","[0-9]{3}-[0-9]{3}-[0-9]{9}",17);
        if(number.endsWith("-000000000"))throw field.invalid("number","The referenced sequence must be positive.");
        LocalDate issue=field.date("issueDate");
        if(issue.isAfter(transportStart))throw field.invalid("issueDate","A supporting document cannot postdate transport start.");
        String authorization=field.optionalCode("authorizationNumber","([0-9]{10}|[0-9]{37}|[0-9]{49})",49);
        if(authorization!=null&&authorization.length()==49){
            String date=issue.format(DateTimeFormatter.ofPattern("ddMMuuuu",Locale.ROOT));
            if(!AccessKey.valid(authorization)||!authorization.substring(0,8).equals(date)||
                    !authorization.substring(8,10).equals(type)||!authorization.substring(24,39).equals(number.replace("-","")))
                throw field.invalid("authorizationNumber","The electronic authorization key does not match the supporting document identity.");
        }
        return catalogs.requireFiscal(CatalogKind.SUPPORTING_DOCUMENT_TYPES,"",type,issue,field.field("typeCode"))
                .map(entry->values("typeCode",type,"number",number,"issueDate",issue.toString(),"authorizationNumber",authorization));
    }
}
