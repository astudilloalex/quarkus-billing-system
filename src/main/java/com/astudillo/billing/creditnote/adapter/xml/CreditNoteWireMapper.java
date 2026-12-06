package com.astudillo.billing.creditnote.adapter.xml;

import com.astudillo.billing.document.domain.FiscalDocument;
import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.xml.adapter.*;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import static com.astudillo.billing.xml.adapter.WireElement.*;
import static com.astudillo.billing.xml.adapter.SalesWireFields.*;

@ApplicationScoped
public class CreditNoteWireMapper implements FiscalWireMapper {
    @Override public DocumentType type(){return DocumentType.CREDIT_NOTE;}
    @Override public WireBody map(FiscalDocument document){
        var data=new SnapshotValues(document.snapshot().fiscalData());
        var info=adjustmentHeader(document,data);
        info.add(decimal("totalSinImpuestos",data.decimal("subtotal"),2));
        info.add(decimal("valorModificacion",data.decimal("total"),2));
        info.add(text("moneda","DOLAR"));
        info.add(totalTaxes(data));info.add(text("motivo",data.text("reason")));
        return new WireBody(List.of(group("infoNotaCredito",info),details(data,"codigoInterno","codigoAdicional")),data.additional());
    }
}
