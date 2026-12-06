package com.astudillo.billing.purchasesettlement.adapter.xml;

import com.astudillo.billing.document.domain.FiscalDocument;
import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.xml.adapter.*;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.*;
import static com.astudillo.billing.xml.adapter.WireElement.*;
import static com.astudillo.billing.xml.adapter.SalesWireFields.*;

/** The supplier-specific 1.1.0 order in SRI 2.34 Annex 17.
 * The original fiscal XSD pin remains required before release. */
@ApplicationScoped
public class PurchaseSettlementWireMapper implements FiscalWireMapper {
    @Override public DocumentType type(){return DocumentType.PURCHASE_SETTLEMENT;}
    @Override public WireBody map(FiscalDocument document){
        var data=new SnapshotValues(document.snapshot().fiscalData());
        var supplier=data.object("supplier");var info=new ArrayList<WireElement>();
        info.add(date("fechaEmision",document.identity().issueDate()));
        issuerInfo(info,document);
        info.add(text("tipoIdentificacionProveedor",supplier.text("identificationTypeCode")));
        info.add(text("razonSocialProveedor",supplier.text("legalName")));
        info.add(text("identificacionProveedor",supplier.text("identificationNumber")));
        optional(info,supplier,"address","direccionProveedor");
        info.add(decimal("totalSinImpuestos",data.decimal("subtotal"),2));
        info.add(decimal("totalDescuento",data.decimal("totalDiscount"),2));
        // Annex 17 expressly includes the percentage in the header group.
        info.add(group("totalConImpuestos",data.rows("taxTotals").stream().map(row->group("totalImpuesto",
                text("codigo",row.text("taxCode")),text("codigoPorcentaje",row.text("rateCode")),
                decimal("baseImponible",row.decimal("taxableBase"),2),decimal("tarifa",row.decimal("rate"),2),
                decimal("valor",row.decimal("amount"),2))).toList()));
        info.add(decimal("importeTotal",data.decimal("total"),2));info.add(text("moneda","DOLAR"));
        info.add(payments(data));
        return new WireBody(List.of(group("infoLiquidacionCompra",info),details(data,"codigoPrincipal","codigoAuxiliar")),data.additional());
    }
}
