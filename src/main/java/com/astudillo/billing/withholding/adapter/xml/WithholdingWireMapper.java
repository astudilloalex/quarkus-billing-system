package com.astudillo.billing.withholding.adapter.xml;

import com.astudillo.billing.document.domain.FiscalDocument;
import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.xml.adapter.*;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static com.astudillo.billing.xml.adapter.WireElement.*;
import static com.astudillo.billing.xml.adapter.SalesWireFields.*;

@ApplicationScoped
public class WithholdingWireMapper implements FiscalWireMapper {
    @Override public DocumentType type(){return DocumentType.WITHHOLDING_CERTIFICATE;}
    @Override public WireBody map(FiscalDocument document){
        var data=new SnapshotValues(document.snapshot().fiscalData());var party=data.object("withheldParty");
        var info=new ArrayList<WireElement>();info.add(date("fechaEmision",document.identity().issueDate()));
        issuerInfo(info,document);
        info.add(text("tipoIdentificacionSujetoRetenido",party.text("identificationTypeCode")));
        optional(info,data,"subjectTypeCode","tipoSujetoRetenido");
        info.add(text("parteRel",data.bool("relatedParty")?"SI":"NO"));
        info.add(text("razonSocialSujetoRetenido",party.text("legalName")));
        info.add(text("identificacionSujetoRetenido",party.text("identificationNumber")));
        info.add(text("periodoFiscal",YearMonth.parse(data.text("fiscalPeriod")).format(DateTimeFormatter.ofPattern("MM/uuuu",Locale.ROOT))));
        return new WireBody(List.of(group("infoCompRetencion",info),group("docsSustento",
                data.rows("supportingDocuments").stream().map(WithholdingWireMapper::source).toList())),data.additional());
    }

    private static WireElement source(SnapshotValues data){
        var fields=new ArrayList<WireElement>();fields.add(text("codSustento",data.text("supportCode")));
        fields.add(text("codDocSustento",data.text("typeCode")));
        fields.add(text("numDocSustento",data.text("number").replace("-","")));
        fields.add(date("fechaEmisionDocSustento",data.date("issueDate")));
        data.optionalText("accountingDate").ifPresent(value->fields.add(date("fechaRegistroContable",data.date("accountingDate"))));
        optional(fields,data,"authorizationNumber","numAutDocSustento");
        fields.add(text("pagoLocExt",data.text("paymentLocationCode")));
        data.optionalObject("foreignPayment").ifPresent(payment -> {
            fields.add(text("tipoRegi",payment.text("regimeCode")));
            fields.add(text("paisEfecPago",payment.text("countryCode")));
            fields.add(text("aplicConvDobTrib",yesNo(payment.bool("treatyApplies"))));
            if (!payment.bool("treatyApplies"))
                fields.add(text("pagExtSujRetNorLeg",yesNo(payment.bool("subjectToIncomeWithholding"))));
            fields.add(text("pagoRegFis",yesNo(payment.bool("preferentialRegime"))));
        });
        fields.add(decimal("totalSinImpuestos",data.decimal("subtotal"),2));
        fields.add(decimal("importeTotal",data.decimal("total"),2));
        fields.add(group("impuestosDocSustento",data.rows("taxes").stream().map(row->group("impuestoDocSustento",
                text("codImpuestoDocSustento",row.text("taxCode")),text("codigoPorcentaje",row.text("rateCode")),
                decimal("baseImponible",row.decimal("taxableBase"),2),decimal("tarifa",row.decimal("rate"),2),
                decimal("valorImpuesto",row.decimal("amount"),2))).toList()));
        fields.add(group("retenciones",data.rows("withholdings").stream().map(WithholdingWireMapper::withholding).toList()));
        fields.add(group("pagos",group("pago",text("formaPago",data.text("paymentMethodCode")),decimal("total",data.decimal("total"),2))));
        return group("docSustento",fields);
    }

    private static String yesNo(boolean value) { return value ? "SI" : "NO"; }

    private static WireElement withholding(SnapshotValues row) {
        var fields = new ArrayList<>(List.of(text("codigo",row.text("taxTypeCode")),
                text("codigoRetencion",row.text("withholdingCode")),decimal("baseImponible",row.decimal("taxableBase"),2),
                decimal("porcentajeRetener",row.decimal("rate"),2),decimal("valorRetenido",row.decimal("amount"),2)));
        row.optionalObject("dividend").ifPresent(d -> fields.add(group("dividendos",date("fechaPagoDiv",d.date("paymentDate")),
                decimal("imRentaSoc",d.decimal("corporateIncomeTax"),2),text("ejerFisUtDiv",d.text("profitYear")))));
        row.optionalObject("banana").ifPresent(b -> fields.add(group("compraCajBanano",text("numCajBan",b.text("boxes")),
                decimal("precCajBan",b.decimal("unitPrice"),2))));
        return group("retencion",fields);
    }
}
