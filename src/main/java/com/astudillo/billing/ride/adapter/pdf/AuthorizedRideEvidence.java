package com.astudillo.billing.ride.adapter.pdf;

import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.ride.application.RideRenderFailure;
import com.astudillo.billing.shared.domain.SriEnvironment;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

record AuthorizedRideEvidence(String authorizationNumber,OffsetDateTime authorizedAt,String environmentLabel,
                              String documentNumber,String issueDate,String emissionType,String providerTaxId) {
    private static final String SIGNATURE="http://www.w3.org/2000/09/xmldsig#";

    static AuthorizedRideEvidence verify(FiscalDocument document,byte[] wrapper,byte[] signedBytes){
        if(document.state()!=DocumentState.AUTHORIZED||document.authorization()==null)throw invalid();
        try{
            Element authorization=parse(wrapper);
            if(!name(authorization).equals("autorizacion")||!value(authorization,"estado").strip().equals("AUTORIZADO"))throw invalid();
            String number=value(authorization,"numeroAutorizacion").strip();
            var at=OffsetDateTime.parse(value(authorization,"fechaAutorizacion").strip());
            String environment=value(authorization,"ambiente").strip();
            var expected=document.identity();var series=expected.series();
            SriEnvironment actual=switch(environment){case "1","PRUEBAS"->SriEnvironment.TEST;
                case "2","PRODUCCION","PRODUCCIÓN"->SriEnvironment.PRODUCTION;default->throw invalid();};
            if(!number.equals(document.authorization().number())||!number.equals(expected.accessKey())||
                    !at.equals(document.authorization().date())||actual!=series.environment())throw invalid();

            Element embedded=parse(value(authorization,"comprobante").strip().getBytes(StandardCharsets.UTF_8));
            Element signed=parse(signedBytes);
            String root=switch(series.documentType()){case INVOICE->"factura";case PURCHASE_SETTLEMENT->"liquidacionCompra";case CREDIT_NOTE->"notaCredito";
                case DEBIT_NOTE->"notaDebito";case WITHHOLDING_CERTIFICATE->"comprobanteRetencion";case DISPATCH_GUIDE->"guiaRemision";};
            if(!name(embedded).equals(root)||!embedded.getAttribute("version").equals(expected.schemaVersion())||
                    !embedded.getAttribute("id").equals("comprobante")||
                    embedded.getElementsByTagNameNS(SIGNATURE,"Signature").getLength()!=1||
                    signed.getElementsByTagNameNS(SIGNATURE,"Signature").getLength()!=1||
                    !fiscal(embedded,0).equals(fiscal(signed,0)))throw invalid();
            var header=child(embedded,"infoTributaria");
            if(!value(header,"claveAcceso").equals(expected.accessKey())||!value(header,"ambiente").equals(series.environment().code())||
                    !value(header,"codDoc").equals(series.documentType().code())||!value(header,"ruc").equals(series.issuerTaxId())||
                    !value(header,"estab").equals(series.establishmentCode())||!value(header,"ptoEmi").equals(series.emissionPointCode())||
                    !value(header,"secuencial").equals(expected.sequence())||!value(header,"tipoEmision").equals("1"))throw invalid();
            String info=switch(series.documentType()){case INVOICE->"infoFactura";case PURCHASE_SETTLEMENT->"infoLiquidacionCompra";case CREDIT_NOTE->"infoNotaCredito";
                case DEBIT_NOTE->"infoNotaDebito";case WITHHOLDING_CERTIFICATE->"infoCompRetencion";case DISPATCH_GUIDE->"infoGuiaRemision";};
            String date=value(child(embedded,info),series.documentType()==com.astudillo.billing.shared.domain.DocumentType.DISPATCH_GUIDE?
                    "fechaIniTransporte":"fechaEmision");
            if(!date.equals(expected.issueDate().format(DateTimeFormatter.ofPattern("dd/MM/uuuu",Locale.ROOT))))throw invalid();
            return new AuthorizedRideEvidence(number,at,environment+" ("+actual.name()+")",
                    value(header,"estab")+"-"+value(header,"ptoEmi")+"-"+value(header,"secuencial"),date,"NORMAL (1)",provider(embedded));
        }catch(RideRenderFailure failure){throw failure;}
        catch(Exception failure){throw invalid();}
    }

    /** Compare all fiscal elements, order, attributes and leaf values, ignoring
     * XML serialization whitespace between elements and the signature envelope. */
    private record FiscalNode(String name,Map<String,String> attrs,String text,List<FiscalNode> children){}
    private static FiscalNode fiscal(Element element,int depth){
        if(depth>64)throw invalid();
        var attrs=new TreeMap<String,String>();
        for(int i=0;i<element.getAttributes().getLength();i++){
            Node attr=element.getAttributes().item(i);
            if(!XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(attr.getNamespaceURI()))attrs.put(qualified(attr),attr.getNodeValue());
        }
        var children=new ArrayList<FiscalNode>();var text=new StringBuilder();
        for(Node item=element.getFirstChild();item!=null;item=item.getNextSibling()){
            if(item instanceof Element child){
                if(SIGNATURE.equals(child.getNamespaceURI())&&name(child).equals("Signature"))continue;
                children.add(fiscal(child,depth+1));
            }else if(item.getNodeType()==Node.TEXT_NODE||item.getNodeType()==Node.CDATA_SECTION_NODE)text.append(item.getNodeValue());
        }
        if(!children.isEmpty()&&!text.toString().isBlank())throw invalid();
        return new FiscalNode(qualified(element),Map.copyOf(attrs),children.isEmpty()?text.toString():null,List.copyOf(children));
    }
    /** Annex 26 printing uses the exact value retained in the authorized XML,
     * not today's deployment provider configuration or a recomputed snapshot. */
    private static String provider(Element receipt){
        Element additional=null;
        for(Node node=receipt.getFirstChild();node!=null;node=node.getNextSibling()){
            if(node instanceof Element element&&name(element).equals("infoAdicional")){
                if(additional!=null)throw invalid();
                additional=element;
            }
        }
        if(additional==null)return null;
        String found=null;
        for(Node node=additional.getFirstChild();node!=null;node=node.getNextSibling()){
            if(node instanceof Element field&&name(field).equals("campoAdicional")&&"RUC Proveedor".equals(field.getAttribute("nombre"))){
                if(found!=null)throw invalid();
                found=field.getTextContent();
                if(!found.matches("[0-9]{13}"))throw invalid();
            }
        }
        return found;
    }
    private static String qualified(Node node){return Objects.toString(node.getNamespaceURI(),"")+"|"+name(node);}
    private static String name(Node node){return node.getLocalName()==null?node.getNodeName():node.getLocalName();}
    private static String value(Element parent,String member){
        Element item=child(parent,member);
        for(Node node=item.getFirstChild();node!=null;node=node.getNextSibling())if(node instanceof Element)throw invalid();
        return item.getTextContent();
    }
    private static Element child(Element parent,String member){
        Element found=null;
        for(Node node=parent.getFirstChild();node!=null;node=node.getNextSibling()){
            if(node instanceof Element element&&name(element).equals(member)){
                if(found!=null)throw invalid();found=element;
            }
        }
        if(found==null)throw invalid();return found;
    }
    private static Element parse(byte[] bytes)throws Exception{
        if(bytes==null||bytes.length==0||bytes.length>16*1024*1024)throw invalid();
        var factory=DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
        factory.setXIncludeAware(false);factory.setExpandEntityReferences(false);
        var builder=factory.newDocumentBuilder();builder.setErrorHandler(new DefaultHandler(){
            @Override public void error(SAXParseException e)throws SAXException{throw e;}
            @Override public void fatalError(SAXParseException e)throws SAXException{throw e;}
        });
        return builder.parse(new ByteArrayInputStream(bytes)).getDocumentElement();
    }
    private static RideRenderFailure invalid(){return new RideRenderFailure(RideRenderFailure.Kind.INVALID_EVIDENCE);}
}
