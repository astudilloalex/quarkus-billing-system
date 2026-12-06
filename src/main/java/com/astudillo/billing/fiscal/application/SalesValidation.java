package com.astudillo.billing.fiscal.application;

import com.astudillo.billing.catalog.application.CatalogService;
import com.astudillo.billing.catalog.domain.CatalogKind;
import com.astudillo.billing.fiscal.domain.*;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.DocumentType;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static com.astudillo.billing.fiscal.application.FiscalFields.values;
import static com.astudillo.billing.fiscal.application.FiscalValidation.validated;

/** Reusable dated party, line, tax and payment rules for the sales-document use cases. */
@ApplicationScoped
public class SalesValidation {
    private final FiscalValidation fiscal;
    private final CatalogService catalogs;
    public SalesValidation(FiscalValidation fiscal,CatalogService catalogs){this.fiscal=fiscal;this.catalogs=catalogs;}

    public record Party(FiscalIdentification.Identification identification,String legalName,String address,String email,String phone){
        public Map<String,Object> snapshot(){
            return values("identificationTypeCode",identification.typeCode(),"identificationNumber",identification.number(),
                    "legalName",legalName,"address",address,"email",email,"phone",phone);
        }
    }
    public record Named(String name,String value){
        public Map<String,Object> snapshot(){return values("name",name,"value",value);}
    }
    public record SaleLine(String productCode,String auxiliaryCode,String description,ExactAmounts.Line amounts,List<Named> attributes){
        public Map<String,Object> snapshot(ExactAmounts.LineAmounts calculated){
            return values("productCode",productCode,"auxiliaryCode",auxiliaryCode,"description",description,
                    "quantity",amounts.quantity(),"unitPrice",amounts.unitPrice(),"discount",calculated.discount(),
                    "net",calculated.net(),"taxes",taxSnapshots(calculated.taxes()),
                    "attributes",attributes.stream().map(Named::snapshot).toList());
        }
    }
    public record Payment(String methodCode,BigDecimal amount,BigDecimal term,String timeUnit){
        public Map<String,Object> snapshot(){return values("methodCode",methodCode,"amount",amount,"term",term,"timeUnit",timeUnit);}
    }

    public Uni<Party> party(FiscalFields fields,DocumentType type,FiscalIdentification.Party role,LocalDate date,String... conditionalFields){
        var allowed=new ArrayList<>(List.of("identificationTypeCode","identificationNumber","legalName","address","email","phone"));
        allowed.addAll(List.of(conditionalFields));fields.only(allowed.toArray(String[]::new));
        String code=fields.code("identificationTypeCode","[0-9]{2}",2);
        String number=fields.text("identificationNumber",20),name=fields.text("legalName",300);
        String address=fields.optionalText("address",300),email=fields.optionalText("email",254),phone=fields.optionalText("phone",30);
        return fiscal.identification(code,number,type,role,date,fields.path())
                .map(identification->new Party(identification,name,address,email,phone));
    }

    public Uni<List<SaleLine>> lines(FiscalFields root,LocalDate date){
        var result=new ArrayList<SaleLine>();
        Uni<Void> work=Uni.createFrom().voidItem();
        for(var field:root.objects("lines",1,1000))work=work.chain(()->line(field,date).invoke(result::add).replaceWithVoid());
        return work.map(ignored->List.copyOf(result));
    }
    private Uni<SaleLine> line(FiscalFields field,LocalDate date){
        field.only("productCode","auxiliaryCode","description","quantity","unitPrice","discount","taxes","attributes");
        String code=field.text("productCode",25),auxiliary=field.optionalText("auxiliaryCode",25),description=field.text("description",300);
        var quantity=field.decimal("quantity",6,12,true);var price=field.decimal("unitPrice",6,12,false);
        var discount=field.money("discount");var attributes=named(field,"attributes",3);
        return taxes(field,"taxes",date).map(taxInputs->new SaleLine(code,auxiliary,description,
                new ExactAmounts.Line(quantity,price,discount,taxInputs),attributes));
    }

    public Uni<List<ExactAmounts.TaxInput>> taxes(FiscalFields root,String member,LocalDate date){
        return taxes(root,member,date,1);
    }
    public Uni<List<ExactAmounts.TaxInput>> taxes(FiscalFields root,String member,LocalDate date,int maximum){
        var result=new ArrayList<ExactAmounts.TaxInput>();
        Uni<Void> work=Uni.createFrom().voidItem();
        for(var field:root.objects(member,1,maximum)){
            field.only("taxCode","rateCode","rate","taxableBase","amount");
            String family=field.code("taxCode","[0-9]",1),code=field.code("rateCode","[0-9]{1,4}",4);
            var rate=field.decimal("rate",2,2,false);var base=field.money("taxableBase");var amount=field.money("amount");
            work=work.chain(()->fiscal.rate(CatalogKind.TAX_RATES,family,code,date,field.field("rateCode"))
                    .invoke(definition->result.add(new ExactAmounts.TaxInput(definition,rate,base,amount))).replaceWithVoid());
        }
        return work.map(ignored->List.copyOf(result));
    }

    public Uni<List<Payment>> payments(FiscalFields root,LocalDate date){
        var result=new ArrayList<Payment>();
        Uni<Void> work=Uni.createFrom().voidItem();
        for(var field:root.objects("payments",1,100)){
            field.only("methodCode","amount","term","timeUnit");
            String method=field.code("methodCode","[0-9]{2}",2);var amount=field.money("amount");
            BigDecimal term=field.present("term")?field.decimal("term",0,12,true):null;
            String unit=field.optionalText("timeUnit",10);
            if((term==null)!=(unit==null))throw field.invalid("term","Payment term and time unit must be provided together.");
            if(unit!=null&&!Set.of("DAYS","MONTHS","YEARS").contains(unit))
                throw field.invalid("timeUnit","Use DAYS, MONTHS or YEARS.");
            work=work.chain(()->catalogs.requireFiscal(CatalogKind.PAYMENT_METHODS,"",method,date,field.field("methodCode"))
                    .invoke(entry->result.add(new Payment(method,amount,term,unit))).replaceWithVoid());
        }
        return work.map(ignored->List.copyOf(result));
    }

    public static List<Map<String,Object>> taxSnapshots(List<ExactAmounts.TaxSummary> taxes){
        return taxes.stream().map(tax->values("taxCode",tax.familyCode(),"rateCode",tax.rateCode(),"rate",tax.rate(),
                "taxableBase",tax.taxableBase(),"amount",tax.amount())).toList();
    }
    public static List<Map<String,Object>> lineSnapshots(List<SaleLine> lines,List<ExactAmounts.LineAmounts> amounts){
        var result=new ArrayList<Map<String,Object>>();
        for(int i=0;i<lines.size();i++){
            moneyWidth(amounts.get(i).net(),"lines["+i+"].net");
            result.add(lines.get(i).snapshot(amounts.get(i)));
        }
        return List.copyOf(result);
    }
    public static void moneyWidth(BigDecimal value,String field){
        // Official 1.x monetary field width is 12 integer digits plus two decimals.
        if(value.precision()-(long)value.scale()>12)throw UseCaseFailure.invalid(field,"The calculated amount exceeds the fiscal field width.");
    }
    public static void totalWidths(BigDecimal subtotal,BigDecimal discount,BigDecimal total,List<ExactAmounts.TaxSummary> taxes){
        moneyWidth(subtotal,"subtotal");moneyWidth(discount,"totalDiscount");moneyWidth(total,"total");
        for(int i=0;i<taxes.size();i++){
            moneyWidth(taxes.get(i).taxableBase(),"taxTotals["+i+"].taxableBase");
            moneyWidth(taxes.get(i).amount(),"taxTotals["+i+"].amount");
        }
    }

    public static List<Named> named(FiscalFields root,String member,int limit){
        var names=new HashSet<String>();var result=new ArrayList<Named>();
        for(var field:root.objects(member,0,limit)){
            field.only("name","value");String name=field.text("name",300),value=field.text("value",300);
            if(!names.add(name.strip().toLowerCase(Locale.ROOT)))throw field.invalid("name","Named fields must be unique.");
            result.add(new Named(name,value));
        }
        return List.copyOf(result);
    }

    /** Reserve one additional-field slot for trusted provider configuration, if applicable. */
    public static List<Map<String,Object>> additional(FiscalFields root,List<Named> contacts){
        var items=new ArrayList<>(named(root,"additionalFields",14));var names=new HashSet<String>();
        for(var item:items){
            String normalized=item.name().strip().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","");
            // Reserve known provider spellings without asserting which one the
            // current official Annex 26 uses. The XML adapter enforces its verified exact name.
            if(Set.of("rucproveedor","rucproveedorsistema","rucproveedordelsistema").contains(normalized))
                throw root.invalid("additionalFields","Provider identification is supplied only by trusted configuration.");
            names.add(item.name().strip().toLowerCase(Locale.ROOT));
        }
        for(var contact:contacts){
            if(!names.add(contact.name().toLowerCase(Locale.ROOT)))throw root.invalid("additionalFields","A contact field is already supplied by the party.");
            items.add(contact);
        }
        if(items.size()>14)throw root.invalid("additionalFields","At most 14 client/contact fields are supported, including named contacts.");
        return items.stream().map(Named::snapshot).toList();
    }

    public static List<Named> contacts(Party party,boolean addressAsAdditional){
        var contacts=new ArrayList<Named>();
        if(addressAsAdditional&&party.address()!=null)contacts.add(new Named("Dirección",party.address()));
        if(party.email()!=null)contacts.add(new Named("Email",party.email()));
        if(party.phone()!=null)contacts.add(new Named("Teléfono",party.phone()));
        return List.copyOf(contacts);
    }
}
