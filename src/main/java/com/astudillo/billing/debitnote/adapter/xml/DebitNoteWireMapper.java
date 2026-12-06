package com.astudillo.billing.debitnote.adapter.xml;

import com.astudillo.billing.document.domain.FiscalDocument;
import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.xml.adapter.*;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import static com.astudillo.billing.xml.adapter.WireElement.*;
import static com.astudillo.billing.xml.adapter.SalesWireFields.*;

@ApplicationScoped
public class DebitNoteWireMapper implements FiscalWireMapper {
    @Override public DocumentType type(){return DocumentType.DEBIT_NOTE;}
    @Override public WireBody map(FiscalDocument document){
        var data=new SnapshotValues(document.snapshot().fiscalData());
        var info=adjustmentHeader(document,data);
        info.add(decimal("totalSinImpuestos",data.decimal("subtotal"),2));
        info.add(taxes(data.rows("taxTotals")));
        info.add(decimal("valorTotal",data.decimal("total"),2));
        // The original 1.0.0 XSD permits absent payments (minOccurs=0).
        // The current 2.34 guide marks payment metadata mandatory; the
        // current issue contract provides no method. Never invent one.
        var reasons=data.rows("reasons").stream().map(row->group("motivo",text("razon",row.text("description")),
                decimal("valor",row.decimal("amount"),2))).toList();
        return new WireBody(List.of(group("infoNotaDebito",info),group("motivos",reasons)),data.additional());
    }
}
