package com.astudillo.billing.signature.adapter.crypto;

import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.*;
import javax.xml.XMLConstants;
import javax.xml.crypto.URIReferenceException;
import javax.xml.crypto.dsig.*;
import javax.xml.crypto.dsig.dom.DOMValidateContext;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;
import static org.junit.jupiter.api.Assertions.*;

/** Independently parse and verify the serialized XML with the JDK verifier, not signing state. */
final class IndependentSignatureCheck {
    private static final String DS=XMLSignature.XMLNS;
    private static final String XADES="http://uri.etsi.org/01903/v1.3.2#";

    private IndependentSignatureCheck(){}

    static Document parse(byte[] xml)throws Exception {
        var factory=DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);factory.setXIncludeAware(false);factory.setExpandEntityReferences(false);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    }

    static boolean verify(byte[] signed,X509Certificate expected)throws Exception {
        var doc=parse(signed);
        var root=doc.getDocumentElement();
        var signature=element(root,DS,"Signature");
        var properties=element(signature,XADES,"SignedProperties");
        var info=element(signature,DS,"KeyInfo");
        var context=new DOMValidateContext(expected.getPublicKey(),signature);
        context.setIdAttributeNS(root,null,"id");
        context.setIdAttributeNS(properties,null,"Id");
        context.setIdAttributeNS(info,null,"Id");
        // Legacy SRI profile only, no global security setting.
        context.setProperty("org.jcp.xml.dsig.secureValidation",Boolean.FALSE);
        var factory=XMLSignatureFactory.getInstance("DOM");
        var allowed=Set.of("#comprobante","#"+properties.getAttribute("Id"),"#"+info.getAttribute("Id"));
        var original=factory.getURIDereferencer();
        context.setURIDereferencer((reference,ctx)->{
            if(!allowed.contains(reference.getURI()))throw new URIReferenceException();
            return original.dereference(reference,ctx);
        });
        var parsed=factory.unmarshalXMLSignature(context);
        return parsed.validate(context);
    }

    static void assertProfile(byte[] signed,X509Certificate expected,Instant instant,String expectedKey)throws Exception {
        assertFiscalProfile(signed,expected,instant,expectedKey,"factura","1.1.0");
        assertEquals("Café & libros <edición>",parse(signed).getDocumentElement().getElementsByTagName("razonSocialComprador").item(0).getTextContent());
    }

    static void assertFiscalProfile(byte[] signed,X509Certificate expected,Instant instant,String expectedKey,String rootName,String version)throws Exception {
        var doc=parse(signed);var root=doc.getDocumentElement();
        assertEquals(rootName,root.getLocalName());assertEquals("comprobante",root.getAttribute("id"));
        assertEquals(version,root.getAttribute("version"));
        assertEquals(expectedKey,root.getElementsByTagName("claveAcceso").item(0).getTextContent());
        var signature=element(root,DS,"Signature");
        assertSame(root,signature.getParentNode());
        var info=element(signature,DS,"KeyInfo");
        var props=element(signature,XADES,"SignedProperties");
        var qualifying=element(signature,XADES,"QualifyingProperties");
        assertEquals("#"+signature.getAttribute("Id"),qualifying.getAttribute("Target"));
        var signedInfo=element(signature,DS,"SignedInfo");
        assertEquals(CanonicalizationMethod.INCLUSIVE,element(signedInfo,DS,"CanonicalizationMethod").getAttribute("Algorithm"));
        assertEquals(SignatureMethod.RSA_SHA1,element(signedInfo,DS,"SignatureMethod").getAttribute("Algorithm"));
        var refs=signedInfo.getElementsByTagNameNS(DS,"Reference");
        assertEquals(3,refs.getLength());
        var byUri=new HashMap<String,Element>();
        for(int i=0;i<refs.getLength();i++){
            Element ref=(Element)refs.item(i);
            assertNull(byUri.put(ref.getAttribute("URI"),ref));
            assertEquals(DigestMethod.SHA1,element(ref,DS,"DigestMethod").getAttribute("Algorithm"));
        }
        var documentReference=byUri.get("#comprobante");
        assertNotNull(documentReference);
        var transforms=documentReference.getElementsByTagNameNS(DS,"Transform");
        assertEquals(2,transforms.getLength());
        assertEquals(Transform.ENVELOPED,((Element)transforms.item(0)).getAttribute("Algorithm"));
        assertEquals(CanonicalizationMethod.INCLUSIVE,((Element)transforms.item(1)).getAttribute("Algorithm"));
        var propertyRef=byUri.get("#"+props.getAttribute("Id"));
        assertNotNull(propertyRef);
        assertEquals("http://uri.etsi.org/01903#SignedProperties",propertyRef.getAttribute("Type"));
        assertNotNull(byUri.get("#"+info.getAttribute("Id")));
        assertEquals("#"+documentReference.getAttribute("Id"),element(props,XADES,"DataObjectFormat").getAttribute("ObjectReference"));
        assertEquals("text/xml",element(props,XADES,"MimeType").getTextContent());
        assertEquals(instant,Instant.parse(element(props,XADES,"SigningTime").getTextContent()));

        byte[] encoded=Base64.getMimeDecoder().decode(element(info,DS,"X509Certificate").getTextContent());
        var actual=(X509Certificate)CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(encoded));
        assertArrayEquals(expected.getEncoded(),actual.getEncoded());
        assertEquals(expected.getSerialNumber().toString(),element(props,DS,"X509SerialNumber").getTextContent());
        assertEquals(expected.getIssuerX500Principal().getName(),element(props,DS,"X509IssuerName").getTextContent());
        var digest=element(props,XADES,"CertDigest");
        assertEquals(DigestMethod.SHA1,element(digest,DS,"DigestMethod").getAttribute("Algorithm"));
        assertArrayEquals(MessageDigest.getInstance("SHA-1").digest(expected.getEncoded()),
                Base64.getMimeDecoder().decode(element(digest,DS,"DigestValue").getTextContent()));
        assertTrue(verify(signed,expected),"All three references and the RSA signature must independently verify.");
    }

    private static Element element(Element root,String namespace,String name) {
        var matches=root.getElementsByTagNameNS(namespace,name);
        assertEquals(1,matches.getLength(),"Expected one "+name);
        return (Element)matches.item(0);
    }
}
