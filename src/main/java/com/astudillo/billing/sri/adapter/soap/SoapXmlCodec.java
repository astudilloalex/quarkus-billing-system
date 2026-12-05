package com.astudillo.billing.sri.adapter.soap;

import com.astudillo.billing.document.domain.SriMessage;
import com.astudillo.billing.shared.domain.SriEnvironment;
import com.astudillo.billing.sri.application.SriGateway.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.transform.*;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

final class SoapXmlCodec {
    static final String SOAP_NS="http://schemas.xmlsoap.org/soap/envelope/";

    private SoapXmlCodec(){}

    static byte[] request(SoapOperation operation,String wireValue) {
        try {
            var bytes=new ByteArrayOutputStream();
            var writer=XMLOutputFactory.newFactory().createXMLStreamWriter(bytes,StandardCharsets.UTF_8.name());
            try {
                writer.writeStartDocument("UTF-8","1.0");
                writer.writeStartElement("soap","Envelope",SOAP_NS);
                writer.writeNamespace("soap",SOAP_NS);
                writer.writeStartElement("soap","Body",SOAP_NS);
                writer.writeStartElement("sri",operation.method,operation.namespace);
                writer.writeNamespace("sri",operation.namespace);
                writer.writeStartElement(operation.parameter);
                writer.writeCharacters(wireValue);
                writer.writeEndElement();writer.writeEndElement();
                writer.writeEndElement();writer.writeEndElement();
                writer.writeEndDocument();writer.flush();
            } finally {writer.close();}
            return bytes.toByteArray();
        } catch(XMLStreamException failure) {
            throw new IllegalStateException("Cannot encode the SRI request.");
        }
    }

    static ReceptionOutcome reception(String requestedKey,int httpStatus,byte[] response) {
        try {
            Element result=result(SoapOperation.RECEPTION,httpStatus,response);
            String original=requiredText(result,"estado",SoapOperation.RECEPTION);
            ReceptionStatus status=switch(original.strip()) {
                case "RECIBIDA"->ReceptionStatus.RECEIVED;
                case "DEVUELTA"->ReceptionStatus.RETURNED;
                default->throw protocol("The reception status was not recognized.");
            };
            var records=new ArrayList<ReceiptRecord>();
            Element items=wireChild(result,"comprobantes",SoapOperation.RECEPTION,false);
            if(items!=null) for(var item:wireList(items,"comprobante",SoapOperation.RECEPTION)) {
                records.add(new ReceiptRecord(optionalText(item,"claveAcceso",SoapOperation.RECEPTION),
                        messages(item,SoapOperation.RECEPTION)));
            }
            return new ReceptionReply(requestedKey,status,original,records);
        } catch(ResponseProblem failure) {return failure.asFailure(SoapOperation.RECEPTION,httpStatus);}
    }

    static AuthorizationOutcome authorization(String requestedKey,int httpStatus,byte[] response) {
        try {
            Element result=result(SoapOperation.AUTHORIZATION,httpStatus,response);
            String queried=requiredText(result,"claveAccesoConsultada",SoapOperation.AUTHORIZATION).strip();
            String countText=requiredText(result,"numeroComprobantes",SoapOperation.AUTHORIZATION).strip();
            int count;
            try {
                if(!countText.matches("[0-9]+")) throw new NumberFormatException();
                count=Integer.parseInt(countText);
            } catch(NumberFormatException invalid) {throw protocol("The authorization record count was invalid.");}
            var records=new ArrayList<AuthorizationRecord>();
            Element items=wireChild(result,"autorizaciones",SoapOperation.AUTHORIZATION,false);
            if(items!=null) for(var item:wireList(items,"autorizacion",SoapOperation.AUTHORIZATION)) {
                records.add(authorizationRecord(item));
            }
            if(count!=records.size()) throw protocol("The reported authorization count does not match the returned records.");
            return new AuthorizationReply(requestedKey,queried,count,records);
        } catch(ResponseProblem failure) {return failure.asFailure(SoapOperation.AUTHORIZATION,httpStatus);}
    }

    private static AuthorizationRecord authorizationRecord(Element item) {
        var operation=SoapOperation.AUTHORIZATION;
        String original=requiredText(item,"estado",operation);
        AuthorizationStatus status=switch(original.strip()) {
            case "AUTORIZADO"->AuthorizationStatus.AUTHORIZED;
            case "NO AUTORIZADO"->AuthorizationStatus.NOT_AUTHORIZED;
            case "EN PROCESO","PPR"->AuthorizationStatus.PENDING;
            default->AuthorizationStatus.UNKNOWN;
        };
        String number=optionalText(item,"numeroAutorizacion",operation);
        String rawTime=optionalText(item,"fechaAutorizacion",operation);
        OffsetDateTime time=null;
        if(rawTime!=null) {
            try {time=OffsetDateTime.parse(rawTime.strip());}
            catch(DateTimeParseException invalid) { /* Preserve the original; reconciliation flags missing valid metadata. */ }
        }
        String rawEnvironment=optionalText(item,"ambiente",operation);
        SriEnvironment environment=rawEnvironment==null?null:switch(rawEnvironment.strip()) {
            case "PRUEBAS","1"->SriEnvironment.TEST;
            case "PRODUCCION","PRODUCCIÓN","2"->SriEnvironment.PRODUCTION;
            default->null;
        };
        String receipt=optionalText(item,"comprobante",operation);
        var identity=receipt==null?null:receiptIdentity(receipt.getBytes(StandardCharsets.UTF_8));
        return new AuthorizationRecord(status,original,number,rawTime,time,rawEnvironment,environment,receipt,identity,
                messages(item,operation),standalone(item));
    }

    static ReceiptIdentity receiptIdentity(byte[] receipt) {
        try {
            var document=parse(receipt);
            var root=document.getDocumentElement();
            Element info=oneChild(root,"infoTributaria",null,false);
            if(info==null) return null;
            Element key=oneChild(info,"claveAcceso",null,true);
            Element environment=oneChild(info,"ambiente",null,true);
            return new ReceiptIdentity(text(key).strip(),text(environment).strip());
        } catch(ResponseProblem invalid) {return null;}
    }

    private static List<SriMessage> messages(Element parent,SoapOperation operation) {
        Element container=wireChild(parent,"mensajes",operation,false);
        if(container==null) return List.of();
        var messages=new ArrayList<SriMessage>();
        for(var entry:wireList(container,"mensaje",operation)) {
            // The official WSDL makes these individual message fields
            // optional; preserve partial records rather than inventing a code.
            messages.add(new SriMessage(optionalText(entry,"identificador",operation),
                    optionalText(entry,"mensaje",operation),operation.operation.name(),
                    optionalText(entry,"tipo",operation),optionalText(entry,"informacionAdicional",operation)));
        }
        return List.copyOf(messages);
    }

    private static Element result(SoapOperation operation,int status,byte[] response) {
        Document document;
        try {document=parse(response);}
        catch(ResponseProblem failure) {
            if(status<200 || status>=300) throw new ResponseProblem(FailureKind.HTTP_STATUS,"SRI returned a non-success HTTP status.");
            throw failure;
        }
        Element envelope=document.getDocumentElement();
        if(matches(envelope,"Envelope",SOAP_NS)) {
            Element body=oneChild(envelope,"Body",SOAP_NS,true);
            var payloads=elements(body);
            if(payloads.size()!=1) throw protocol("The SOAP body must have one response or fault.");
            Element payload=payloads.getFirst();
            if(matches(payload,"Fault",SOAP_NS))
                throw new ResponseProblem(FailureKind.SOAP_FAULT,"The SRI service returned a SOAP fault.");
            if(status<200 || status>=300)
                throw new ResponseProblem(FailureKind.HTTP_STATUS,"SRI returned a non-success HTTP status.");
            if(!matches(payload,operation.responseMethod(),operation.namespace))
                throw protocol("The SOAP operation response was not recognized.");
            return wireChild(payload,operation.result,operation,true);
        }
        if(status<200 || status>=300)
            throw new ResponseProblem(FailureKind.HTTP_STATUS,"SRI returned a non-success HTTP status.");
        throw protocol("A SOAP 1.1 envelope was expected.");
    }

    private static String requiredText(Element parent,String name,SoapOperation operation) {
        String value=text(wireChild(parent,name,operation,true));
        if(value.isBlank()) throw protocol("A required SRI response field was empty.");
        return value;
    }

    private static String optionalText(Element parent,String name,SoapOperation operation) {
        Element element=wireChild(parent,name,operation,false);
        return element==null?null:text(element);
    }

    private static String text(Element element) {
        if(!elements(element).isEmpty()) throw protocol("A response text field contained unexpected nested elements.");
        return element.getTextContent();
    }

    private static List<Element> elements(Element parent) {
        var result=new ArrayList<Element>();
        for(Node node=parent.getFirstChild();node!=null;node=node.getNextSibling())
            if(node instanceof Element element) result.add(element);
        return result;
    }

    private static Element wireChild(Element parent,String name,SoapOperation operation,boolean required) {
        return unique(elements(parent).stream().filter(element->matchesWire(element,name,operation)).toList(),required);
    }

    private static Element oneChild(Element parent,String name,String namespace,boolean required) {
        return unique(elements(parent).stream().filter(element->matches(element,name,namespace)).toList(),required);
    }

    private static Element unique(List<Element> elements,boolean required) {
        if(elements.size()>1 || (required && elements.isEmpty())) throw protocol("A required response element was missing or duplicated.");
        return elements.isEmpty()?null:elements.getFirst();
    }

    private static List<Element> wireList(Element parent,String name,SoapOperation operation) {
        var elements=elements(parent);
        if(elements.stream().anyMatch(element->!matchesWire(element,name,operation)))
            throw protocol("An SRI response list contained unrecognized elements.");
        return elements;
    }

    private static boolean matchesWire(Element element,String name,SoapOperation operation) {
        return matches(element,name,null)||matches(element,name,operation.namespace);
    }

    private static boolean matches(Element element,String name,String namespace) {
        return element!=null && name.equals(element.getLocalName()) && Objects.equals(namespace,element.getNamespaceURI());
    }

    static Document parse(byte[] response) {
        if(response==null || response.length==0) throw malformed();
        try {
            var factory=DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities",false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd",false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
            var builder=factory.newDocumentBuilder();
            builder.setEntityResolver((publicId,systemId)->{throw new SAXException("External resources are disabled.");});
            builder.setErrorHandler(new DefaultHandler(){
                @Override public void error(SAXParseException failure)throws SAXException {throw failure;}
                @Override public void fatalError(SAXParseException failure)throws SAXException {throw failure;}
            });
            return builder.parse(new ByteArrayInputStream(response));
        } catch(ParserConfigurationException failure) {
            throw new IllegalStateException("Cannot configure the secure SOAP parser.");
        } catch(SAXException|IOException invalid) {throw malformed();}
    }

    private static byte[] standalone(Element element) {
        try {
            var factory=TransformerFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET,"");
            var transformer=factory.newTransformer();
            transformer.setOutputProperty(OutputKeys.ENCODING,"UTF-8");
            transformer.setOutputProperty(OutputKeys.INDENT,"no");
            transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION,"no");
            var bytes=new ByteArrayOutputStream();
            // Serialize the actual returned element, including its embedded
            // receipt and all fields. Do not reconstruct it from our DTO.
            transformer.transform(new DOMSource(element),new StreamResult(bytes));
            return bytes.toByteArray();
        } catch(TransformerException invalid){throw protocol("The returned authorization element could not be retained.");}
    }

    private static ResponseProblem protocol(String safeDetail){return new ResponseProblem(FailureKind.UNRECOGNIZED_RESPONSE,safeDetail);}
    private static ResponseProblem malformed(){return new ResponseProblem(FailureKind.MALFORMED_RESPONSE,"The SRI response was not well-formed XML.");}

    static final class ResponseProblem extends RuntimeException {
        private final FailureKind kind;
        ResponseProblem(FailureKind kind,String detail){super(detail);this.kind=kind;}
        Failure asFailure(SoapOperation operation,int httpStatus) {
            return new Failure(operation.operation,kind,operation==SoapOperation.RECEPTION,httpStatus,getMessage());
        }
    }
}
