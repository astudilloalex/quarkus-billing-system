package com.astudillo.billing.sri.adapter.soap;

import com.astudillo.billing.numbering.domain.AccessKey;
import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.shared.domain.SriEnvironment;
import com.astudillo.billing.sri.application.SriGateway.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Base64;
import javax.xml.XMLConstants;
import javax.xml.transform.dom.DOMSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import static org.junit.jupiter.api.Assertions.*;

class OfficialSoapContractTest {
    static final String KEY=AccessKey.generate(LocalDate.of(2025,2,7),DocumentType.INVOICE,"0100000000001",
            SriEnvironment.TEST,"001","002",1,"01234567");

    @Test void pinnedOfficialWsdlBindingsAndRequestPayloadsValidateOffline()throws Exception {
        assertTrue(new SoapContractPins().verified(),"Both official WSDL pins and bindings must be available.");
        for(var operation:SoapOperation.values()) {
            Schema schema=inlineSchema(operation);
            String value=operation==SoapOperation.RECEPTION?Base64.getEncoder().encodeToString(receipt().getBytes(StandardCharsets.UTF_8)):KEY;
            var request=SoapXmlCodec.request(operation,value);
            Element payload=(Element)SoapXmlCodec.parse(request).getElementsByTagNameNS(operation.namespace,operation.method).item(0);
            validate(schema,payload);
            assertEquals(value,payload.getFirstChild().getTextContent());
        }
    }

    @Test void officialSchemasValidateQualifiedRecordsAndCodecPreservesTheirEvidence()throws Exception {
        String r=SoapOperation.RECEPTION.namespace;
        String receivePayload="""
            <r:validarComprobanteResponse xmlns:r="%s">
              <RespuestaRecepcionComprobante><estado>DEVUELTA</estado><comprobantes>
                <r:comprobante><claveAcceso>%s</claveAcceso><mensajes>
                  <r:mensaje><identificador>35</identificador><mensaje>Café</mensaje><tipo>ERROR</tipo></r:mensaje>
                  <r:mensaje><mensaje>Partial message</mensaje></r:mensaje>
                </mensajes></r:comprobante>
              </comprobantes></RespuestaRecepcionComprobante>
            </r:validarComprobanteResponse>
            """.formatted(r,KEY);
        validate(inlineSchema(SoapOperation.RECEPTION),SoapXmlCodec.parse(bytes(receivePayload)).getDocumentElement());
        var receive=assertInstanceOf(ReceptionReply.class,SoapXmlCodec.reception(KEY,200,bytes(envelope(receivePayload))));
        assertEquals(ReceptionStatus.RETURNED,receive.status());
        assertEquals("Café",receive.allMessages().getFirst().message());
        assertNull(receive.allMessages().getLast().code(),"An optional code must not be invented.");

        String a=SoapOperation.AUTHORIZATION.namespace;
        String authorizePayload="""
            <a:autorizacionComprobanteResponse xmlns:a="%s">
              <RespuestaAutorizacionComprobante><claveAccesoConsultada>%s</claveAccesoConsultada>
                <numeroComprobantes>1</numeroComprobantes><autorizaciones>
                  <a:autorizacion><estado>AUTORIZADO</estado><numeroAutorizacion>%s</numeroAutorizacion>
                    <fechaAutorizacion>2025-02-07T12:00:00-05:00</fechaAutorizacion><ambiente>PRUEBAS</ambiente>
                    <comprobante><![CDATA[%s]]></comprobante>
                    <mensajes><a:mensaje><identificador>60</identificador><mensaje>Café</mensaje><tipo>ADVERTENCIA</tipo></a:mensaje></mensajes>
                  </a:autorizacion>
                </autorizaciones>
              </RespuestaAutorizacionComprobante>
            </a:autorizacionComprobanteResponse>
            """.formatted(a,KEY,KEY,receipt());
        validate(inlineSchema(SoapOperation.AUTHORIZATION),SoapXmlCodec.parse(bytes(authorizePayload)).getDocumentElement());
        var authorization=assertInstanceOf(AuthorizationReply.class,SoapXmlCodec.authorization(KEY,200,bytes(envelope(authorizePayload))));
        var record=authorization.records().getFirst();
        assertEquals(AuthorizationStatus.AUTHORIZED,record.status());
        assertEquals(new ReceiptIdentity(KEY,"1"),record.receiptIdentity());
        assertEquals(receipt(),record.embeddedReceipt());
        var returned=SoapXmlCodec.parse(record.authorizationElement()).getDocumentElement();
        assertEquals(a,returned.getNamespaceURI(),"Standalone serialization retains the returned element's namespace.");
        assertEquals(receipt(),returned.getElementsByTagName("comprobante").item(0).getTextContent());
    }

    private static Schema inlineSchema(SoapOperation operation)throws Exception {
        String name=operation==SoapOperation.RECEPTION?"RecepcionComprobantesOffline.wsdl":"AutorizacionComprobantesOffline.wsdl";
        try(var stream=OfficialSoapContractTest.class.getClassLoader().getResourceAsStream("sri/wsdl/"+name)) {
            assertNotNull(stream);
            var doc=SoapXmlCodec.parse(stream.readAllBytes());
            var schemas=doc.getElementsByTagNameNS(XMLConstants.W3C_XML_SCHEMA_NS_URI,"schema");
            assertEquals(1,schemas.getLength());
            var factory=SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD,"");
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
            return factory.newSchema(new DOMSource(schemas.item(0)));
        }
    }

    private static void validate(Schema schema,Element payload)throws Exception {
        var validator=schema.newValidator();
        validator.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD,"");
        validator.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
        validator.validate(new DOMSource(payload));
    }
    static String receipt(){return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><factura id=\"comprobante\" version=\"1.1.0\">"+
            "<infoTributaria><ambiente>1</ambiente><claveAcceso>"+KEY+"</claveAcceso></infoTributaria>"+
            "<infoFactura><razonSocialComprador>Café &amp; libros</razonSocialComprador></infoFactura></factura>";}
    static byte[] bytes(String xml){return xml.getBytes(StandardCharsets.UTF_8);}
    static String envelope(String payload){return "<soap:Envelope xmlns:soap=\""+SoapXmlCodec.SOAP_NS+"\"><soap:Body>"+payload+"</soap:Body></soap:Envelope>";}
}
