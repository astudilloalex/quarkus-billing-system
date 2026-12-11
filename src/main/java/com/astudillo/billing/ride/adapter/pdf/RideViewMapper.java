package com.astudillo.billing.ride.adapter.pdf;

import com.astudillo.billing.document.domain.FiscalDocument;
import com.astudillo.billing.ride.application.RideRenderFailure;
import com.astudillo.billing.ride.domain.RideView;
import com.astudillo.billing.ride.domain.RideView.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Converts already calculated, immutable fiscal values into typed display rows. No fiscal arithmetic. */
final class RideViewMapper {
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("dd/MM/uuuu",Locale.ROOT);
    private RideViewMapper(){}
    static RideView map(FiscalDocument document,AuthorizedRideEvidence evidence,String barcode){
        var data=new Values(document.snapshot().fiscalData());var issuer=document.snapshot().issuer();
        var identity=List.of(fact("Document number (No.)",evidence.documentNumber()),fact("Issue date (Fecha de emisión)",evidence.issueDate()),
                fact("Authorization number (Número de autorización)",evidence.authorizationNumber()),
                fact("Authorization date and time",evidence.authorizedAt().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)),
                fact("Environment (Ambiente)",evidence.environmentLabel()),fact("Emission type (Tipo de emisión)",evidence.emissionType()));
        var company=new ArrayList<Fact>();
        company.add(fact("RUC",issuer.taxId()));company.add(fact("Legal name",issuer.legalName()));
        optional(company,"Trade name",issuer.tradeName());company.add(fact("Head office address",issuer.headOfficeAddress()));
        company.add(fact("Establishment address",issuer.establishmentAddress()));
        company.add(fact("Accounting required (Obligado a llevar contabilidad)",issuer.accountingRequired()?"SI":"NO"));
        optional(company,"Special taxpayer (Contribuyente especial)",issuer.specialTaxpayerNumber());
        optional(company,"Withholding agent (Agente de retención)",issuer.withholdingAgentCode());
        if(issuer.rimpeTaxpayer())company.add(fact("Tax regime","CONTRIBUYENTE RÉGIMEN RIMPE"));
        var sections=new ArrayList<Section>();
        String title=switch(document.identity().series().documentType()){
            case INVOICE -> {invoice(data,sections);yield "FACTURA";}
            case PURCHASE_SETTLEMENT -> {purchase(data,sections);yield "LIQUIDACIÓN DE COMPRA";}
            case CREDIT_NOTE -> {credit(data,sections);yield "NOTA DE CRÉDITO";}
            case DEBIT_NOTE -> {debit(data,sections);yield "NOTA DE DÉBITO";}
            case WITHHOLDING_CERTIFICATE -> {withholding(data,sections);yield "COMPROBANTE DE RETENCIÓN";}
            case DISPATCH_GUIDE -> {guide(data,sections);yield "GUÍA DE REMISIÓN";}
        };
        var additional=new ArrayList<>(data.rows("additionalFields").stream().map(row->fact(row.text("name"),row.text("value"))).toList());
        // The managed provider field is added at XML preparation, not supplied
        // by a client. Retain that historical authorized value in the RIDE.
        if(evidence.providerTaxId()!=null)additional.add(fact("RUC Proveedor",evidence.providerTaxId()));
        if(!additional.isEmpty())sections.add(new Section("Additional information",additional,List.of()));
        return new RideView(title,document.identity().accessKey(),barcode,identity,company,sections);
    }

    private static void invoice(Values data,List<Section> sections){
        sections.add(new Section("Buyer",party(data.object("buyer")),List.of()));
        data.opt("dispatchGuideNumber").ifPresent(value->sections.add(new Section("Dispatch reference",List.of(fact("Dispatch guide",value)),List.of())));
        sections.add(new Section("Invoice items",List.of(),List.of(saleLines(data.rows("lines")))));
        sections.add(new Section("Taxes and totals",List.of(fact("Subtotal",data.money("subtotal")),
                fact("Total discount",data.money("totalDiscount")),fact("Total (Importe total)","USD "+data.money("total"))),
                List.of(taxes("Tax groups",data.rows("taxTotals")))));
        sections.add(new Section("Payments",List.of(),List.of(new Table("Payment allocations",List.of("Method code","Amount","Term"),
                data.rows("payments").stream().map(row->row(row.text("methodCode"),row.money("amount"),
                        row.optDecimal("term").map(value->value+" "+row.text("timeUnit")).orElse(""))).toList()))));
    }
    private static void purchase(Values data,List<Section> sections){
        sections.add(new Section("Supplier (Proveedor)",party(data.object("supplier")),List.of()));
        sections.add(new Section("Purchase items",List.of(),List.of(saleLines(data.rows("lines")))));
        sections.add(new Section("Purchase taxes and totals",List.of(fact("Subtotal",data.money("subtotal")),
                fact("Total discount",data.money("totalDiscount")),fact("Total (Importe total)","USD "+data.money("total"))),
                List.of(taxes("Tax groups",data.rows("taxTotals")))));
        sections.add(new Section("Payments",List.of(),List.of(new Table("Payment allocations",List.of("Method code","Amount","Term"),
                data.rows("payments").stream().map(row->row(row.text("methodCode"),row.money("amount"),
                        row.optDecimal("term").map(value->value+" "+row.text("timeUnit")).orElse(""))).toList()))));
    }
    private static void credit(Values data,List<Section> sections){
        sections.add(new Section("Buyer",party(data.object("buyer")),List.of()));
        var facts=new ArrayList<>(reference(data.object("modifiedDocument")));
        facts.add(fact("Reason (Motivo)",data.text("reason")));
        sections.add(new Section("Modified document",facts,List.of()));
        sections.add(new Section("Credited items",List.of(),List.of(saleLines(data.rows("lines")))));
        sections.add(new Section("Credit adjustment",List.of(fact("Subtotal",data.money("subtotal")),
                fact("Total discount",data.money("totalDiscount")),fact("Modification amount (Valor modificación)","USD "+data.money("total"))),
                List.of(taxes("Tax groups",data.rows("taxTotals")))));
    }
    private static void debit(Values data,List<Section> sections){
        sections.add(new Section("Buyer",party(data.object("buyer")),List.of()));
        sections.add(new Section("Modified document",reference(data.object("modifiedDocument")),List.of()));
        sections.add(new Section("Debit reasons",List.of(),List.of(new Table("Charges",List.of("Reason","Value"),
                data.rows("reasons").stream().map(row->row(row.text("description"),row.money("amount"))).toList()))));
        sections.add(new Section("Debit adjustment",List.of(fact("Subtotal",data.money("subtotal")),
                fact("Total (Valor total)","USD "+data.money("total"))),List.of(taxes("Taxes",data.rows("taxTotals")))));
    }
    private static void withholding(Values data,List<Section> sections){
        var facts=new ArrayList<>(party(data.object("withheldParty")));
        data.opt("subjectTypeCode").ifPresent(value->facts.add(fact("Foreign subject type",value)));
        facts.add(fact("Fiscal period (Período fiscal)",java.time.YearMonth.parse(data.text("fiscalPeriod"))
                .format(DateTimeFormatter.ofPattern("MM/uuuu",Locale.ROOT))));
        facts.add(fact("Related party",data.bool("relatedParty")?"SI":"NO"));
        sections.add(new Section("Withheld party",facts,List.of()));
        for(var source:data.rows("supportingDocuments")){
            var details=new ArrayList<Fact>();
            details.add(fact("Support classification",source.text("supportCode")));details.add(fact("Source type",source.text("typeCode")));
            details.add(fact("Source number",source.text("number")));details.add(fact("Source issue date",source.date("issueDate")));
            source.opt("accountingDate").ifPresent(value->details.add(fact("Accounting date",source.date("accountingDate"))));
            source.opt("authorizationNumber").ifPresent(value->details.add(fact("Source authorization",value)));
            details.add(fact("Source subtotal",source.money("subtotal")));details.add(fact("Source total",source.money("total")));
            details.add(fact("Payment location",source.text("paymentLocationCode")));details.add(fact("Payment method",source.text("paymentMethodCode")));
            details.add(fact("Payment amount",source.money("total")));details.add(fact("Source amount withheld",source.money("totalWithheld")));
            var retained=new Table("Withholdings",List.of("Tax type","Withholding code","Base","Rate %","Amount retained"),
                    source.rows("withholdings").stream().map(row->row(row.text("taxTypeCode"),row.text("withholdingCode"),
                            row.money("taxableBase"),row.number("rate"),row.money("amount"))).toList());
            sections.add(new Section("Supporting document "+source.text("number"),details,
                    List.of(taxes("Source taxes",source.rows("taxes")),retained)));
        }
        sections.add(new Section("Total withheld (Valor retenido)",List.of(fact("Total withheld","USD "+data.money("totalWithheld"))),List.of()));
    }
    private static void guide(Values data,List<Section> sections){
        var header=new ArrayList<>(party(data.object("carrier")));
        header.add(fact("Departure address",data.text("departureAddress")));header.add(fact("Vehicle plate",data.text("vehiclePlate")));
        header.add(fact("Transport start date",data.date("transportStartDate")));header.add(fact("Transport end date",data.date("transportEndDate")));
        sections.add(new Section("Carrier and transport",header,List.of()));
        for(var recipient:data.rows("recipients")){
            var facts=new ArrayList<>(party(recipient));
            facts.add(fact("Movement reason (Motivo traslado)",recipient.text("transferReason")));
            recipient.opt("route").ifPresent(value->facts.add(fact("Route",value)));
            recipient.opt("destinationEstablishmentCode").ifPresent(value->facts.add(fact("Destination establishment",value)));
            recipient.opt("customsDocument").ifPresent(value->facts.add(fact("Customs document",value)));
            recipient.optObject("supportingDocument").ifPresent(value->facts.addAll(reference(value)));
            var goods=new Table("Transported goods",List.of("Product code","Description","Quantity"),
                    recipient.rows("items").stream().map(row->row(product(row),description(row),row.number("quantity"))).toList());
            sections.add(new Section("Recipient destination",facts,List.of(goods)));
        }
    }

    private static Table saleLines(List<Values> lines){
        return new Table("Details",List.of("Product code","Description","Quantity","Unit price","Discount","Net"),
                lines.stream().map(line->row(product(line),description(line),line.number("quantity"),line.price("unitPrice"),
                        line.money("discount"),line.money("net"))).toList());
    }
    private static Table taxes(String title,List<Values> taxes){
        return new Table(title,List.of("Tax code","Rate code","Rate %","Taxable base","Tax amount"),
                taxes.stream().map(tax->row(tax.text("taxCode"),tax.text("rateCode"),tax.number("rate"),
                        tax.money("taxableBase"),tax.money("amount"))).toList());
    }
    private static String product(Values row){
        return row.text("productCode")+row.opt("auxiliaryCode").map(value->" / "+value).orElse("");
    }
    private static String description(Values row){
        var attributes=row.rows("attributes");
        return row.text("description")+(attributes.isEmpty()?"": " ("+String.join("; ",attributes.stream()
                .map(attribute->attribute.text("name")+": "+attribute.text("value")).toList())+")");
    }
    private static List<Fact> party(Values party){
        var result=new ArrayList<Fact>();
        result.add(fact("Legal name",party.text("legalName")));result.add(fact("Identification type",party.text("identificationTypeCode")));
        result.add(fact("Identification",party.text("identificationNumber")));
        party.opt("address").ifPresent(value->result.add(fact("Address",value)));
        party.opt("email").ifPresent(value->result.add(fact("Email",value)));
        party.opt("phone").ifPresent(value->result.add(fact("Phone",value)));
        return result;
    }
    private static List<Fact> reference(Values source){
        var facts=new ArrayList<Fact>();
        facts.add(fact("Source type",source.text("typeCode")));facts.add(fact("Source number",source.text("number")));
        facts.add(fact("Source issue date",source.date("issueDate")));
        source.opt("authorizationNumber").ifPresent(value->facts.add(fact("Source authorization",value)));
        return facts;
    }
    private static Fact fact(String name,String value){
        if(value==null)throw invalid();return new Fact(name,value);
    }
    private static void optional(List<Fact> facts,String label,String value){if(value!=null&&!value.isBlank())facts.add(fact(label,value));}
    private static Row row(String... cells){return new Row(List.of(cells));}
    private static RideRenderFailure invalid(){return new RideRenderFailure(RideRenderFailure.Kind.INVALID_EVIDENCE);}

    private record Values(Map<?,?> data){
        String text(String key){if(data.get(key) instanceof String value)return value;throw invalid();}
        Optional<String> opt(String key){return data.get(key)==null?Optional.empty():Optional.of(text(key));}
        BigDecimal decimal(String key){if(data.get(key) instanceof BigDecimal value)return value;throw invalid();}
        String money(String key){return decimal(key).setScale(2,RoundingMode.UNNECESSARY).toPlainString();}
        String number(String key){return decimal(key).stripTrailingZeros().toPlainString();}
        String price(String key){var value=decimal(key);return value.setScale(Math.max(2,value.stripTrailingZeros().scale()),RoundingMode.UNNECESSARY).toPlainString();}
        Optional<String> optDecimal(String key){return data.get(key)==null?Optional.empty():Optional.of(number(key));}
        String date(String key){return LocalDate.parse(text(key)).format(DATE);}
        boolean bool(String key){if(data.get(key) instanceof Boolean value)return value;throw invalid();}
        Values object(String key){if(data.get(key) instanceof Map<?,?> value)return new Values(value);throw invalid();}
        Optional<Values> optObject(String key){return data.get(key)==null?Optional.empty():Optional.of(object(key));}
        List<Values> rows(String key){
            if(!(data.get(key) instanceof List<?> values))throw invalid();
            return values.stream().map(value->{if(value instanceof Map<?,?> map)return new Values(map);throw invalid();}).toList();
        }
    }
}
