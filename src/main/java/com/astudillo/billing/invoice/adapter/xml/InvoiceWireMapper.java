package com.astudillo.billing.invoice.adapter.xml;

import com.astudillo.billing.document.domain.FiscalDocument;
import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.xml.adapter.*;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.*;
import static com.astudillo.billing.xml.adapter.WireElement.*;
import static com.astudillo.billing.xml.adapter.SalesWireFields.*;

/** Invoice 1.1.0 body in the order described by the SRI legacy offline specification. */
@ApplicationScoped
public class InvoiceWireMapper implements FiscalWireMapper {
    @Override public DocumentType type(){return DocumentType.INVOICE;}

    @Override public WireBody map(FiscalDocument document){
        var data=new SnapshotValues(document.snapshot().fiscalData());var buyer=data.object("buyer");
        var info=new ArrayList<WireElement>();
        info.add(date("fechaEmision",document.identity().issueDate()));
        issuerInfo(info,document);
        buyerIdentity(info,buyer);
        optional(info,data,"dispatchGuideNumber","guiaRemision");
        buyerNameAndNumber(info,buyer);
        optional(info,buyer,"address","direccionComprador");
        info.add(decimal("totalSinImpuestos",data.decimal("subtotal"),2));
        info.add(decimal("totalDescuento",data.decimal("totalDiscount"),2));
        info.add(totalTaxes(data));
        info.add(text("propina","0.00"));
        info.add(decimal("importeTotal",data.decimal("total"),2));
        info.add(text("moneda","DOLAR"));
        info.add(payments(data));
        return new WireBody(List.of(group("infoFactura",info),details(data,"codigoPrincipal","codigoAuxiliar")),data.additional());
    }
}
