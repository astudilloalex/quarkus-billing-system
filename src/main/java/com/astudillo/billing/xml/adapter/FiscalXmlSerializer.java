package com.astudillo.billing.xml.adapter;

import com.astudillo.billing.document.domain.FiscalDocument;
import com.astudillo.billing.xml.application.FiscalXmlFailure;
import com.astudillo.billing.xml.adapter.FiscalWireMapper.WireBody;
import static com.astudillo.billing.xml.adapter.WireElement.*;
import static com.astudillo.billing.xml.application.FiscalXmlFailure.Kind.INVALID_WIRE_DATA;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

final class FiscalXmlSerializer {
    private final ProviderRucPolicy provider;

    FiscalXmlSerializer(ProviderRucPolicy provider) {this.provider=provider;}

    byte[] serialize(FiscalDocument document,WireBody body) {
        var identity=document.identity();
        var definition=SriXmlDefinition.select(identity.series().documentType(),identity.schemaVersion());
        if(body.children().isEmpty() || !definition.infoElement().equals(body.children().getFirst().name()) ||
                body.children().stream().anyMatch(node -> Set.of("infoTributaria","infoAdicional","Signature").contains(node.name())))
            throw new FiscalXmlFailure(INVALID_WIRE_DATA,"The mapper did not supply the selected document's fiscal body.");
        var fields=provider.fields(body.additionalFields());
        var bytes=new ByteArrayOutputStream();
        try {
            var writer=XMLOutputFactory.newFactory().createXMLStreamWriter(bytes,StandardCharsets.UTF_8.name());
            try {
                writer.writeStartDocument(StandardCharsets.UTF_8.name(),"1.0");
                writer.writeStartElement(definition.root());
                writer.writeAttribute("id","comprobante");
                writer.writeAttribute("version",definition.version());
                write(writer,taxInformation(document));
                for(var node:body.children()) write(writer,node);
                if(!fields.isEmpty()) {
                    var elements=fields.stream().map(f->withAttributes("campoAdicional",Map.of("nombre",f.name()),f.value())).toList();
                    write(writer,group("infoAdicional",elements));
                }
                writer.writeEndElement();
                writer.writeEndDocument();
                writer.flush();
            } finally {writer.close();}
            return bytes.toByteArray();
        } catch(XMLStreamException invalid) {
            throw new FiscalXmlFailure(INVALID_WIRE_DATA,"The fiscal body could not be serialized as UTF-8 XML.");
        }
    }

    private static WireElement taxInformation(FiscalDocument document) {
        var id=document.identity();
        var issuer=document.snapshot().issuer();
        var series=id.series();
        var children=new ArrayList<WireElement>();
        children.add(text("ambiente",series.environment().code()));
        children.add(text("tipoEmision","1"));
        children.add(text("razonSocial",issuer.legalName()));
        optional(children,"nombreComercial",issuer.tradeName());
        children.add(text("ruc",issuer.taxId()));
        children.add(text("claveAcceso",id.accessKey()));
        children.add(text("codDoc",series.documentType().code()));
        children.add(text("estab",series.establishmentCode()));
        children.add(text("ptoEmi",series.emissionPointCode()));
        children.add(text("secuencial",id.sequence()));
        children.add(text("dirMatriz",issuer.headOfficeAddress()));
        optional(children,"agenteRetencion",issuer.withholdingAgentCode());
        // The existing boolean covers the standard RIMPE legend only.
        // Negocio Popular is a distinct classification, not inferred here.
        if(issuer.rimpeTaxpayer()) children.add(text("contribuyenteRimpe","CONTRIBUYENTE RÉGIMEN RIMPE"));
        return group("infoTributaria",children);
    }

    private static void optional(List<WireElement> nodes,String name,String value) {
        if(value!=null && !value.isBlank()) nodes.add(text(name,value));
    }

    private static void write(XMLStreamWriter writer,WireElement node) throws XMLStreamException {
        writer.writeStartElement(node.name());
        for(var attribute:node.attributes().entrySet()) writer.writeAttribute(attribute.getKey(),attribute.getValue());
        if(node.value()!=null) writer.writeCharacters(node.value());
        for(var child:node.children()) write(writer,child);
        writer.writeEndElement();
    }
}
