package com.astudillo.billing.dispatchguide.adapter.xml;

import com.astudillo.billing.document.domain.FiscalDocument;
import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.xml.adapter.*;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.*;
import static com.astudillo.billing.xml.adapter.WireElement.*;
import static com.astudillo.billing.xml.adapter.SalesWireFields.*;

@ApplicationScoped
public class DispatchGuideWireMapper implements FiscalWireMapper {
    @Override public DocumentType type(){return DocumentType.DISPATCH_GUIDE;}
    @Override public WireBody map(FiscalDocument document){
        var data=new SnapshotValues(document.snapshot().fiscalData());var carrier=data.object("carrier");
        var issuer=document.snapshot().issuer();var info=new ArrayList<WireElement>();
        optional(info,"dirEstablecimiento",issuer.establishmentAddress());
        info.add(text("dirPartida",data.text("departureAddress")));
        info.add(text("razonSocialTransportista",carrier.text("legalName")));
        info.add(text("tipoIdentificacionTransportista",carrier.text("identificationTypeCode")));
        info.add(text("rucTransportista",carrier.text("identificationNumber")));
        info.add(text("obligadoContabilidad",issuer.accountingRequired()?"SI":"NO"));
        optional(info,"contribuyenteEspecial",issuer.specialTaxpayerNumber());
        info.add(date("fechaIniTransporte",data.date("transportStartDate")));
        info.add(date("fechaFinTransporte",data.date("transportEndDate")));
        info.add(text("placa",data.text("vehiclePlate")));
        return new WireBody(List.of(group("infoGuiaRemision",info),group("destinatarios",
                data.rows("recipients").stream().map(DispatchGuideWireMapper::recipient).toList())),data.additional());
    }

    private static WireElement recipient(SnapshotValues data){
        var fields=new ArrayList<WireElement>();
        // The declared type is used for validation and retained in the
        // snapshot. The earlier official 1.1.0 recipient profile has no type node.
        fields.add(text("identificacionDestinatario",data.text("identificationNumber")));
        fields.add(text("razonSocialDestinatario",data.text("legalName")));
        fields.add(text("dirDestinatario",data.text("address")));
        fields.add(text("motivoTraslado",data.text("transferReason")));
        optional(fields,data,"customsDocument","docAduaneroUnico");
        optional(fields,data,"destinationEstablishmentCode","codEstabDestino");
        optional(fields,data,"route","ruta");
        data.optionalObject("supportingDocument").ifPresent(reference->{
            fields.add(text("codDocSustento",reference.text("typeCode")));
            fields.add(text("numDocSustento",reference.text("number")));
            optional(fields,reference,"authorizationNumber","numAutDocSustento");
            fields.add(date("fechaEmisionDocSustento",reference.date("issueDate")));
        });
        fields.add(group("detalles",data.rows("items").stream().map(DispatchGuideWireMapper::item).toList()));
        return group("destinatario",fields);
    }
    private static WireElement item(SnapshotValues data){
        var fields=new ArrayList<WireElement>();fields.add(text("codigoInterno",data.text("productCode")));
        optional(fields,data,"auxiliaryCode","codigoAdicional");
        fields.add(text("descripcion",data.text("description")));
        fields.add(variable("cantidad",data.decimal("quantity"),6));
        attributes(data).ifPresent(fields::add);
        return group("detalle",fields);
    }
}
