package com.astudillo.billing.xml.adapter;

import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.xml.application.FiscalXml;
import com.astudillo.billing.xml.application.FiscalXmlFailure;
import static com.astudillo.billing.xml.application.FiscalXmlFailure.Kind.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.ls.LSInput;
import org.w3c.dom.ls.LSResourceResolver;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Compiles only explicitly pinned, content-hashed classpath resources. No schema,
 * import, DTD, or document-supplied hint can trigger network or filesystem access.
 * Contract absence is a typed configuration failure, never a successful check.
 */
final class LocalSchemaRegistry {
    static final String SIGNATURE_NS="http://www.w3.org/2000/09/xmldsig#";
    private static final String INDEX="sri/schema-pins.properties";
    private static final int MAX_XML_BYTES=16*1024*1024;

    @FunctionalInterface
    interface ResourceSource { byte[] read(String path) throws IOException; }
    private record Resource(String path,String sha256) {}
    private record Dependency(String type,String namespace,String systemId,Resource resource) {}
    private record Loaded(Schema schema,boolean signatureRequired) {}

    private final Properties pins;
    private final ResourceSource source;
    private final Map<SriXmlDefinition,Loaded> schemas=new ConcurrentHashMap<>();

    LocalSchemaRegistry(Properties pins,ResourceSource source) {
        this.pins=new Properties();this.pins.putAll(pins);this.source=source;
    }

    static LocalSchemaRegistry fromClasspath() {
        var loader=LocalSchemaRegistry.class.getClassLoader();
        var properties=new Properties();
        try(var stream=loader.getResourceAsStream(INDEX)) {
            if(stream!=null) properties.load(new InputStreamReader(stream,StandardCharsets.UTF_8));
        } catch(IOException malformed) {throw unavailable("The local XML pin index could not be loaded.");}
        return new LocalSchemaRegistry(properties,path->{
            try(var stream=loader.getResourceAsStream(path)) {
                if(stream==null) throw new FileNotFoundException();
                return stream.readAllBytes();
            }
        });
    }

    Optional<String> providerFieldName() {return Optional.ofNullable(pins.getProperty("provider-field")).filter(name->!name.isBlank());}

    FiscalXml.Validation validate(DocumentType type,String version,byte[] bytes,FiscalXml.Stage stage) {
        var definition=SriXmlDefinition.select(type,version);
        Objects.requireNonNull(stage);
        Document document=parse(bytes);
        verifyRoot(document,definition);
        int allSignatures=document.getElementsByTagNameNS(SIGNATURE_NS,"Signature").getLength();
        if(stage==FiscalXml.Stage.UNSIGNED && allSignatures!=0)
            throw new FiscalXmlFailure(INVALID_XML,"An unsigned fiscal document must not already contain a signature.");
        if(stage==FiscalXml.Stage.SIGNED && (allSignatures!=1 || directCount(document.getDocumentElement(),SIGNATURE_NS,"Signature")!=1))
            throw new FiscalXmlFailure(INVALID_XML,"A signed fiscal document requires exactly one enveloped signature.");
        var loaded=schemas.computeIfAbsent(definition,this::compile);
        if(stage==FiscalXml.Stage.UNSIGNED && loaded.signatureRequired())
            return FiscalXml.Validation.DEFERRED_TO_SIGNATURE;
        try {
            var validator=loaded.schema().newValidator();
            validator.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD,"");
            validator.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
            validator.setResourceResolver(resolver());
            validator.setErrorHandler(STRICT);
            validator.validate(new StreamSource(new ByteArrayInputStream(bytes)));
            return FiscalXml.Validation.FULL_SCHEMA;
        } catch(SAXParseException invalid) {
            throw new FiscalXmlFailure(INVALID_XML,diagnostic("The document does not satisfy the pinned XML schema",invalid));
        } catch(SAXException|IOException invalid) {
            throw new FiscalXmlFailure(INVALID_XML,"The document could not be validated against the pinned XML schema.");
        }
    }

    private Loaded compile(SriXmlDefinition definition) {
        String prefix=definition.pinPrefix();
        var root=resource(prefix);
        String required=pin(prefix+"signature-required");
        if(!required.equals("true") && !required.equals("false"))
            throw unavailable("The signature cardinality has not been pinned.");
        try {
            var factory=SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD,"");
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
            factory.setResourceResolver(resolver());
            factory.setErrorHandler(STRICT);
            var input=new StreamSource(new ByteArrayInputStream(read(root)));
            input.setSystemId("urn:billing:sri:"+definition.type().code()+":"+definition.version());
            return new Loaded(factory.newSchema(input),Boolean.parseBoolean(required));
        } catch(SAXParseException invalid) {
            throw unavailable(diagnostic("The pinned XML schema could not be compiled",invalid));
        } catch(SAXException invalid) {
            throw unavailable("The pinned XML schema could not be compiled.");
        }
    }

    private LSResourceResolver resolver() {
        var dependencies=new ArrayList<Dependency>();
        String ids=pins.getProperty("imports","");
        for(String id:ids.split(",")) {
            if(id.isBlank()) continue;
            String prefix="import."+id.strip()+".";
            dependencies.add(new Dependency(pins.getProperty(prefix+"type",XMLConstants.W3C_XML_SCHEMA_NS_URI),
                    pins.getProperty(prefix+"namespace",""),pin(prefix+"system-id"),resource(prefix)));
        }
        return (type,namespaceURI,publicId,systemId,baseUri) -> {
            var matches=dependencies.stream().filter(d->d.type().equals(type) &&
                    d.namespace().equals(Objects.toString(namespaceURI,"")) && d.systemId().equals(systemId)).toList();
            if(matches.size()!=1) throw unavailable("An XML schema dependency is not explicitly pinned.");
            var resource=matches.getFirst().resource();
            return new LocalInput(publicId,systemId,baseUri,new ByteArrayInputStream(read(resource)));
        };
    }

    private Resource resource(String prefix) {
        String path=pin(prefix+"resource");
        String hash=pin(prefix+"sha256");
        if(!path.startsWith("sri/") || path.contains("..") || path.contains("\\") || !path.matches("[A-Za-z0-9_/ .-]+")
                || !hash.matches("[0-9a-f]{64}")) throw unavailable("An XML schema resource pin is invalid.");
        return new Resource(path,hash);
    }

    private String pin(String key) {
        String value=pins.getProperty(key);
        if(value==null || value.isBlank()) throw unavailable("Required official XML schema pins are missing.");
        return value;
    }

    private byte[] read(Resource resource) {
        try {
            var bytes=source.read(resource.path());
            if(bytes==null || bytes.length==0) throw unavailable("A pinned XML schema resource is absent.");
            String actual=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            if(!actual.equals(resource.sha256())) throw unavailable("A pinned XML schema resource failed its SHA-256 check.");
            return bytes;
        } catch(IOException|NoSuchAlgorithmException failure) {
            throw unavailable("A pinned XML schema resource could not be read.");
        }
    }

    private static Document parse(byte[] bytes) {
        if(bytes==null || bytes.length==0 || bytes.length>MAX_XML_BYTES)
            throw new FiscalXmlFailure(INVALID_XML,"A nonempty fiscal XML document within the size limit is required.");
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
            builder.setErrorHandler(STRICT);
            builder.setEntityResolver((publicId,systemId)->{throw new SAXException("External XML resources are disabled.");});
            return builder.parse(new ByteArrayInputStream(bytes));
        } catch(SAXParseException invalid) {
            throw new FiscalXmlFailure(INVALID_XML,diagnostic("Malformed or unsupported fiscal XML",invalid));
        } catch(ParserConfigurationException failure) {
            throw unavailable("The local secure XML parser could not be configured.");
        } catch(SAXException|IOException invalid) {
            throw new FiscalXmlFailure(INVALID_XML,"The fiscal XML could not be parsed safely.");
        }
    }

    private static void verifyRoot(Document document,SriXmlDefinition definition) {
        Element root=document.getDocumentElement();
        if(root==null || !definition.root().equals(root.getLocalName()) || root.getNamespaceURI()!=null ||
                !"comprobante".equals(root.getAttribute("id")) || !definition.version().equals(root.getAttribute("version")))
            throw new FiscalXmlFailure(INVALID_XML,"The fiscal root, id or XML version does not match the selected contract.");
        Element info=requiredChild(root,"infoTributaria");
        if(!definition.type().code().equals(requiredChild(info,"codDoc").getTextContent()))
            throw new FiscalXmlFailure(INVALID_XML,"The fiscal document type code does not match the selected contract.");
    }

    private static Element requiredChild(Element parent,String name) {
        Element child=null;
        for(Node node=parent.getFirstChild();node!=null;node=node.getNextSibling()) {
            if(node instanceof Element element && element.getNamespaceURI()==null && name.equals(element.getLocalName())) {
                if(child!=null) throw new FiscalXmlFailure(INVALID_XML,"A required fiscal header element is duplicated.");
                child=element;
            }
        }
        if(child==null) throw new FiscalXmlFailure(INVALID_XML,"A required fiscal header element is missing.");
        return child;
    }

    private static int directCount(Element parent,String namespace,String name) {
        int count=0;
        for(Node node=parent.getFirstChild();node!=null;node=node.getNextSibling()) {
            if(node instanceof Element element && namespace.equals(element.getNamespaceURI()) && name.equals(element.getLocalName())) count++;
        }
        return count;
    }

    private static String diagnostic(String message,SAXParseException failure) {
        // Parser messages can echo private fiscal values. Only retain location
        // and a safely bounded XSD validation error identifier.
        String code=Objects.toString(failure.getMessage(),"").split(":",2)[0];
        String safeCode=code.matches("cvc-[A-Za-z0-9.-]{1,60}")?" ("+code+")":"";
        return message+safeCode+" at line "+Math.max(0,failure.getLineNumber())+
                ", column "+Math.max(0,failure.getColumnNumber())+".";
    }

    private static FiscalXmlFailure unavailable(String detail) {return new FiscalXmlFailure(CONTRACT_UNAVAILABLE,detail);}

    private static final DefaultHandler STRICT=new DefaultHandler() {
        @Override public void error(SAXParseException failure) throws SAXException {throw failure;}
        @Override public void fatalError(SAXParseException failure) throws SAXException {throw failure;}
    };

    private static final class LocalInput implements LSInput {
        private InputStream bytes;
        private Reader characters;
        private String data,publicId,systemId,baseUri,encoding;
        private boolean certified;
        LocalInput(String publicId,String systemId,String baseUri,InputStream bytes) {
            this.publicId=publicId;this.systemId=systemId;this.baseUri=baseUri;this.bytes=bytes;
        }
        public Reader getCharacterStream(){return characters;}
        public void setCharacterStream(Reader stream){characters=stream;}
        public InputStream getByteStream(){return bytes;}
        public void setByteStream(InputStream stream){bytes=stream;}
        public String getStringData(){return data;}
        public void setStringData(String value){data=value;}
        public String getSystemId(){return systemId;}
        public void setSystemId(String value){systemId=value;}
        public String getPublicId(){return publicId;}
        public void setPublicId(String value){publicId=value;}
        public String getBaseURI(){return baseUri;}
        public void setBaseURI(String value){baseUri=value;}
        public String getEncoding(){return encoding;}
        public void setEncoding(String value){encoding=value;}
        public boolean getCertifiedText(){return certified;}
        public void setCertifiedText(boolean value){certified=value;}
    }
}
