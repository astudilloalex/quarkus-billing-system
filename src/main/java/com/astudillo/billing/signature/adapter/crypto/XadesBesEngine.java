package com.astudillo.billing.signature.adapter.crypto;

import com.astudillo.billing.certificate.domain.SigningIdentity;
import com.astudillo.billing.numbering.domain.AccessKey;
import com.astudillo.billing.signature.application.FiscalSigner;
import com.astudillo.billing.signature.application.SigningFailure;
import static com.astudillo.billing.signature.application.SigningFailure.Kind.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.GeneralSecurityException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import javax.security.auth.x500.X500Principal;
import javax.xml.XMLConstants;
import javax.xml.crypto.MarshalException;
import javax.xml.crypto.URIReferenceException;
import javax.xml.crypto.dom.DOMStructure;
import javax.xml.crypto.dsig.*;
import javax.xml.crypto.dsig.dom.DOMSignContext;
import javax.xml.crypto.dsig.spec.C14NMethodParameterSpec;
import javax.xml.crypto.dsig.spec.TransformParameterSpec;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.*;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * SRI's documented XAdES-BES 1.3.2 enveloped profile (offline sheet 2.32,
 * section 6 and Annex 14). JDK XMLDSig performs canonicalization, digests
 * and RSA signature. The legacy SHA-1 profile is confined to this adapter.
 */
final class XadesBesEngine {
    static final String DS=XMLSignature.XMLNS;
    static final String XADES="http://uri.etsi.org/01903/v1.3.2#";
    static final String SIGNED_PROPERTIES_TYPE="http://uri.etsi.org/01903#SignedProperties";
    private static final Map<String,String> ROOT_CODES=Map.of("factura","01","liquidacionCompra","03","notaCredito","04","notaDebito","05",
            "guiaRemision","06","comprobanteRetencion","07");
    private final Clock clock;

    XadesBesEngine(Clock clock){this.clock=clock;}

    FiscalSigner.Signed sign(SigningIdentity identity,byte[] unsignedXml) {
        Document document=parse(unsignedXml);
        Element root=document.getDocumentElement();
        checkFiscalRoot(document,root);
        Instant instant=clock.instant();
        X509Certificate certificate=credential(identity,instant);
        try {
            String suffix=UUID.randomUUID().toString();
            String signatureId="Signature-"+suffix;
            String signatureValueId="SignatureValue-"+suffix;
            String propertiesId="SignedProperties-"+suffix;
            String propertiesRefId="Reference-Properties-"+suffix;
            String keyInfoId="Certificate-"+suffix;
            String fiscalRefId="Reference-Document-"+suffix;
            String objectId="Object-"+suffix;
            var factory=XMLSignatureFactory.getInstance("DOM");
            var digest=factory.newDigestMethod(DigestMethod.SHA1,null);
            var enveloped=factory.newTransform(Transform.ENVELOPED,(TransformParameterSpec)null);
            var propertiesRef=factory.newReference("#"+propertiesId,digest,List.of(canonicalTransform(factory)),
                    SIGNED_PROPERTIES_TYPE,propertiesRefId);
            var certificateRef=factory.newReference("#"+keyInfoId,digest,List.of(canonicalTransform(factory)),null,null);
            var fiscalRef=factory.newReference("#comprobante",digest,List.of(enveloped,canonicalTransform(factory)),null,fiscalRefId);
            var signedInfo=factory.newSignedInfo(
                    factory.newCanonicalizationMethod(CanonicalizationMethod.INCLUSIVE,(C14NMethodParameterSpec)null),
                    factory.newSignatureMethod(SignatureMethod.RSA_SHA1,null),
                    List.of(propertiesRef,certificateRef,fiscalRef));
            var keyFactory=factory.getKeyInfoFactory();
            var keyInfo=keyFactory.newKeyInfo(List.of(keyFactory.newX509Data(List.of(certificate)),
                    keyFactory.newKeyValue(certificate.getPublicKey())),keyInfoId);

            var qualifying=properties(document,certificate,instant,signatureId,propertiesId,fiscalRefId);
            var signedProperties=(Element)qualifying.getFirstChild();
            var object=factory.newXMLObject(List.of(new DOMStructure(qualifying)),objectId,null,null);
            var signature=factory.newXMLSignature(signedInfo,keyInfo,List.of(object),signatureId,signatureValueId);

            var context=new DOMSignContext(identity.privateKey(),root);
            context.setDefaultNamespacePrefix("ds");
            context.setIdAttributeNS(root,null,"id");
            context.setIdAttributeNS(signedProperties,null,"Id");
            // The SRI legacy RSA-SHA1 profile requires a per-context
            // compatibility setting. No JVM-wide XML security property is
            // changed. Only these three generated same-document references
            // can be resolved, and the input parser remains hardened.
            context.setProperty("org.jcp.xml.dsig.secureValidation",Boolean.FALSE);
            var allowed=Set.of("#comprobante","#"+propertiesId,"#"+keyInfoId);
            var defaultResolver=factory.getURIDereferencer();
            context.setURIDereferencer((reference,cryptoContext)-> {
                if(!allowed.contains(reference.getURI()))throw new URIReferenceException("Non-local fiscal reference refused.");
                return defaultResolver.dereference(reference,cryptoContext);
            });
            signature.sign(context);
            byte[] serialized=serialize(document);
            return new FiscalSigner.Signed(serialized,sha256(certificate.getEncoded()),instant);
        } catch(GeneralSecurityException|XMLSignatureException|MarshalException|TransformerException failure) {
            throw new SigningFailure(SIGNING_ERROR,"The fiscal XML signature could not be generated.");
        }
    }

    private static X509Certificate credential(SigningIdentity identity,Instant now) {
        try {
            if(identity==null||!(identity.privateKey() instanceof RSAPrivateKey privateKey)||identity.certificate()==null||
                    !(identity.certificate().getPublicKey() instanceof RSAPublicKey publicKey)||
                    publicKey.getModulus().bitLength()<2048||!publicKey.getModulus().equals(privateKey.getModulus()))
                throw new GeneralSecurityException();
            var certificate=identity.certificate();
            certificate.checkValidity(Date.from(now));
            boolean[] usage=certificate.getKeyUsage();
            if(usage!=null&&!(usage.length>0&&usage[0])&&!(usage.length>1&&usage[1]))throw new GeneralSecurityException();
            return certificate;
        } catch(GeneralSecurityException invalid) {
            throw new SigningFailure(CREDENTIAL_UNAVAILABLE,"The selected certificate is not a valid matching RSA signing credential.");
        }
    }

    private static Element properties(Document document,X509Certificate certificate,Instant instant,String signatureId,
                                      String propertiesId,String fiscalRefId)throws GeneralSecurityException {
        Element qualifying=document.createElementNS(XADES,"xades:QualifyingProperties");
        qualifying.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI,"xmlns:xades",XADES);
        qualifying.setAttribute("Target","#"+signatureId);
        Element signed=child(qualifying,XADES,"xades:SignedProperties");
        signed.setAttribute("Id",propertiesId);
        signed.setIdAttribute("Id",true);
        Element signature=child(signed,XADES,"xades:SignedSignatureProperties");
        text(signature,XADES,"xades:SigningTime",instant.toString());
        Element certificateList=child(signature,XADES,"xades:SigningCertificate");
        Element cert=child(certificateList,XADES,"xades:Cert");
        Element certDigest=child(cert,XADES,"xades:CertDigest");
        child(certDigest,DS,"ds:DigestMethod").setAttribute("Algorithm",DigestMethod.SHA1);
        text(certDigest,DS,"ds:DigestValue",Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-1").digest(certificate.getEncoded())));
        Element serial=child(cert,XADES,"xades:IssuerSerial");
        text(serial,DS,"ds:X509IssuerName",certificate.getIssuerX500Principal().getName(X500Principal.RFC2253));
        text(serial,DS,"ds:X509SerialNumber",certificate.getSerialNumber().toString());
        Element objects=child(signed,XADES,"xades:SignedDataObjectProperties");
        Element format=child(objects,XADES,"xades:DataObjectFormat");
        format.setAttribute("ObjectReference","#"+fiscalRefId);
        text(format,XADES,"xades:Description","contenido comprobante");
        text(format,XADES,"xades:MimeType","text/xml");
        return qualifying;
    }

    private static Element child(Element parent,String ns,String name) {
        var element=parent.getOwnerDocument().createElementNS(ns,name);
        parent.appendChild(element);return element;
    }
    private static void text(Element parent,String ns,String name,String value){child(parent,ns,name).setTextContent(value);}
    private static String sha256(byte[] bytes)throws GeneralSecurityException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static Transform canonicalTransform(XMLSignatureFactory factory)throws GeneralSecurityException {
        return factory.newTransform(CanonicalizationMethod.INCLUSIVE,(TransformParameterSpec)null);
    }

    private static void checkFiscalRoot(Document document,Element root) {
        if(root==null||root.getNamespaceURI()!=null||!ROOT_CODES.containsKey(root.getLocalName())||
                !"comprobante".equals(root.getAttribute("id"))||root.getAttribute("version").isBlank()||
                document.getElementsByTagNameNS(DS,"Signature").getLength()!=0)
            throw invalidXml();
        var elements=document.getElementsByTagName("*");
        for(int i=0;i<elements.getLength();i++) {
            Element element=(Element)elements.item(i);
            if(element!=root&&("comprobante".equals(element.getAttribute("id"))||
                    "comprobante".equals(element.getAttribute("Id"))||"comprobante".equals(element.getAttribute("ID"))))
                throw invalidXml();
        }
        Element tax=oneChild(root,"infoTributaria");
        String key=oneChild(tax,"claveAcceso").getTextContent();
        String code=oneChild(tax,"codDoc").getTextContent();
        if(!AccessKey.valid(key)||!ROOT_CODES.get(root.getLocalName()).equals(code)||!key.substring(8,10).equals(code))
            throw invalidXml();
    }

    private static Element oneChild(Element parent,String name) {
        Element found=null;
        for(Node node=parent.getFirstChild();node!=null;node=node.getNextSibling())
            if(node instanceof Element element&&element.getNamespaceURI()==null&&name.equals(element.getLocalName())){
                if(found!=null)throw invalidXml();found=element;
            }
        if(found==null)throw invalidXml();return found;
    }

    private static Document parse(byte[] bytes) {
        if(bytes==null||bytes.length==0||bytes.length>16*1024*1024)throw invalidXml();
        try {
            var factory=DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);factory.setXIncludeAware(false);factory.setExpandEntityReferences(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities",false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd",false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
            var builder=factory.newDocumentBuilder();
            builder.setEntityResolver((p,s)->{throw new SAXException("External XML resources are disabled.");});
            builder.setErrorHandler(new DefaultHandler(){
                @Override public void error(SAXParseException e)throws SAXException{throw e;}
                @Override public void fatalError(SAXParseException e)throws SAXException{throw e;}
            });
            return builder.parse(new ByteArrayInputStream(bytes));
        } catch(Exception invalid){throw invalidXml();}
    }

    private static byte[] serialize(Document document)throws TransformerException {
        var factory=TransformerFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET,"");
        var transformer=factory.newTransformer();
        transformer.setOutputProperty(OutputKeys.ENCODING,StandardCharsets.UTF_8.name());
        transformer.setOutputProperty(OutputKeys.INDENT,"no");
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION,"no");
        var bytes=new ByteArrayOutputStream();
        transformer.transform(new DOMSource(document),new StreamResult(bytes));
        return bytes.toByteArray();
    }

    private static SigningFailure invalidXml(){return new SigningFailure(INVALID_XML,"Validated unsigned fiscal XML with its original root and access key is required.");}
}
