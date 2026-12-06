package com.astudillo.billing.xml.adapter;

import com.astudillo.billing.document.domain.FiscalDocument;
import java.math.BigDecimal;
import java.util.*;
import static com.astudillo.billing.xml.adapter.WireElement.*;

/** Ordered shared wire fragments for the supported sales-document profiles. */
public final class SalesWireFields {
    private SalesWireFields(){}
    public static void optional(List<WireElement> result,String name,String value){
        if(value!=null&&!value.isBlank())result.add(text(name,value));
    }
    public static void optional(List<WireElement> result,SnapshotValues source,String member,String name){
        source.optionalText(member).ifPresent(value->result.add(text(name,value)));
    }
    public static WireElement variable(String name,BigDecimal amount,int maximum){
        int places=Math.max(2,amount.stripTrailingZeros().scale());
        if(places>maximum)throw new com.astudillo.billing.xml.application.FiscalXmlFailure(
                com.astudillo.billing.xml.application.FiscalXmlFailure.Kind.INVALID_WIRE_DATA,"A decimal exceeds the fiscal precision.");
        return decimal(name,amount,places);
    }
    public static void issuerInfo(List<WireElement> info,FiscalDocument document){
        var issuer=document.snapshot().issuer();
        optional(info,"dirEstablecimiento",issuer.establishmentAddress());
        optional(info,"contribuyenteEspecial",issuer.specialTaxpayerNumber());
        info.add(text("obligadoContabilidad",issuer.accountingRequired()?"SI":"NO"));
    }
    public static void buyerIdentity(List<WireElement> info,SnapshotValues buyer){
        info.add(text("tipoIdentificacionComprador",buyer.text("identificationTypeCode")));
    }
    public static void buyerNameAndNumber(List<WireElement> info,SnapshotValues buyer){
        info.add(text("razonSocialComprador",buyer.text("legalName")));
        info.add(text("identificacionComprador",buyer.text("identificationNumber")));
    }
    public static List<WireElement> adjustmentHeader(FiscalDocument document,SnapshotValues data){
        var info=new ArrayList<WireElement>();var buyer=data.object("buyer");
        var issuer=document.snapshot().issuer();var reference=data.object("modifiedDocument");
        info.add(date("fechaEmision",document.identity().issueDate()));
        optional(info,"dirEstablecimiento",issuer.establishmentAddress());
        buyerIdentity(info,buyer);buyerNameAndNumber(info,buyer);
        optional(info,"contribuyenteEspecial",issuer.specialTaxpayerNumber());
        info.add(text("obligadoContabilidad",issuer.accountingRequired()?"SI":"NO"));
        info.add(text("codDocModificado",reference.text("typeCode")));
        info.add(text("numDocModificado",reference.text("number")));
        info.add(date("fechaEmisionDocSustento",reference.date("issueDate")));
        return info;
    }
    /** Header totals use code, rate code, taxable base and value, not a duplicate percentage. */
    public static WireElement totalTaxes(SnapshotValues data){
        return group("totalConImpuestos",data.rows("taxTotals").stream().map(row->group("totalImpuesto",
                text("codigo",row.text("taxCode")),text("codigoPorcentaje",row.text("rateCode")),
                decimal("baseImponible",row.decimal("taxableBase"),2),decimal("valor",row.decimal("amount"),2))).toList());
    }
    public static WireElement taxes(List<SnapshotValues> rows){
        return group("impuestos",rows.stream().map(row->group("impuesto",
                text("codigo",row.text("taxCode")),text("codigoPorcentaje",row.text("rateCode")),
                decimal("tarifa",row.decimal("rate"),2),decimal("baseImponible",row.decimal("taxableBase"),2),
                decimal("valor",row.decimal("amount"),2))).toList());
    }
    public static Optional<WireElement> attributes(SnapshotValues row){
        var attrs=row.rows("attributes");
        if(attrs.isEmpty())return Optional.empty();
        return Optional.of(group("detallesAdicionales",attrs.stream().map(item->
                withAttributes("detAdicional",Map.of("nombre",item.text("name"),"valor",item.text("value")),null)).toList()));
    }
    public static WireElement details(SnapshotValues data,String primaryCode,String auxiliaryCode){
        var details=new ArrayList<WireElement>();
        for(var row:data.rows("lines")){
            var item=new ArrayList<WireElement>();
            item.add(text(primaryCode,row.text("productCode")));
            optional(item,row,"auxiliaryCode",auxiliaryCode);
            item.add(text("descripcion",row.text("description")));
            item.add(variable("cantidad",row.decimal("quantity"),6));
            item.add(variable("precioUnitario",row.decimal("unitPrice"),6));
            item.add(decimal("descuento",row.decimal("discount"),2));
            item.add(decimal("precioTotalSinImpuesto",row.decimal("net"),2));
            attributes(row).ifPresent(item::add);
            item.add(taxes(row.rows("taxes")));
            details.add(group("detalle",item));
        }
        return group("detalles",details);
    }
    public static WireElement payments(SnapshotValues data){
        var payments=new ArrayList<WireElement>();
        for(var row:data.rows("payments")){
            var payment=new ArrayList<WireElement>();
            payment.add(text("formaPago",row.text("methodCode")));
            payment.add(decimal("total",row.decimal("amount"),2));
            row.optionalDecimal("term").ifPresent(term->{
                payment.add(decimal("plazo",term,0));
                String unit=switch(row.text("timeUnit")){
                    case "DAYS"->"dias";case "MONTHS"->"meses";case "YEARS"->"años";
                    default->throw new com.astudillo.billing.xml.application.FiscalXmlFailure(
                            com.astudillo.billing.xml.application.FiscalXmlFailure.Kind.INVALID_WIRE_DATA,"Unknown accepted payment term unit.");
                };
                payment.add(text("unidadTiempo",unit));
            });
            payments.add(group("pago",payment));
        }
        return group("pagos",payments);
    }
}
