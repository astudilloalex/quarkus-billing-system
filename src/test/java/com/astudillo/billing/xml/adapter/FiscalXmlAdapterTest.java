package com.astudillo.billing.xml.adapter;

import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.numbering.domain.*;
import com.astudillo.billing.shared.domain.*;
import com.astudillo.billing.xml.adapter.FiscalWireMapper.*;
import com.astudillo.billing.xml.application.*;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.charset.Charset;
import java.time.format.DateTimeFormatter;
import java.util.zip.ZipInputStream;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import static com.astudillo.billing.xml.adapter.WireElement.*;
import static com.astudillo.billing.xml.application.FiscalXml.Stage.*;
import static com.astudillo.billing.xml.application.FiscalXml.Validation.*;
import static com.astudillo.billing.xml.application.FiscalXmlFailure.Kind.*;
import static com.astudillo.billing.shared.domain.DocumentType.*;
import static org.junit.jupiter.api.Assertions.*;

class FiscalXmlAdapterTest {
    private static final LocalDate DATE=LocalDate.of(2025,2,7);
    private static final String TAX_ID="0100000000001";
    private static final String ESCAPED="Café & libros <edición>";
    private static final String SCHEMA_RESOURCE="sri/test/root.xsd";

    @Test
    void allWireRootsUseSnapshotIdentityOrderedBodyAndEscapedText() throws Exception {
        var serializer=new FiscalXmlSerializer(new ProviderRucPolicy(Optional.empty(),Optional.empty(),false));
        for(var type:DocumentType.values()) {
            var doc=accepted(type);
            var definition=SriXmlDefinition.select(type,doc.identity().schemaVersion());
            var body=wireFixture(type);
            byte[] bytes=serializer.serialize(doc,body);
            var xml=parse(bytes);
            var root=xml.getDocumentElement();
            assertEquals(definition.root(),root.getTagName());
            assertEquals("comprobante",root.getAttribute("id"));
            assertEquals(definition.version(),root.getAttribute("version"));
            var expected=new ArrayList<String>();
            expected.add("infoTributaria");
            body.children().forEach(node->expected.add(node.name()));
            expected.add("infoAdicional");
            assertEquals(expected,childNames(root));
            var header=(Element)root.getFirstChild();
            assertEquals(List.of("ambiente","tipoEmision","razonSocial","nombreComercial","ruc","claveAcceso","codDoc","estab",
                    "ptoEmi","secuencial","dirMatriz","agenteRetencion","contribuyenteRimpe"),childNames(header));
            assertEquals("1",value(header,"ambiente"));
            assertEquals("1",value(header,"tipoEmision"));
            assertEquals(type.code(),value(header,"codDoc"));
            assertEquals(ESCAPED,value(header,"razonSocial"));
            assertEquals(doc.identity().accessKey(),value(header,"claveAcceso"));
            assertEquals("001",value(header,"estab"));
            assertEquals("002",value(header,"ptoEmi"));
            assertEquals("000000010",value(header,"secuencial"));
            var additional=(Element)root.getElementsByTagName("campoAdicional").item(0);
            assertEquals("Note",additional.getAttribute("nombre"));
            assertEquals(ESCAPED,additional.getTextContent());
            String utf8=new String(bytes,StandardCharsets.UTF_8);
            assertTrue(utf8.contains("encoding=\"UTF-8\""));
            assertTrue(utf8.contains("Café &amp; libros &lt;edición&gt;"));
            assertFalse(utf8.contains("E-"));
        }
        assertEquals("07/02/2025",date("fecha",DATE).value());
        assertEquals("12.500000",decimal("cantidad",new BigDecimal("12.5"),6).value());
        assertEquals("0.00",decimal("valor",BigDecimal.ZERO,2).value());
        assertEquals(INVALID_WIRE_DATA,assertThrows(FiscalXmlFailure.class,
                ()->decimal("valor",new BigDecimal("1.001"),2)).kind());
    }

    @Test
    void providerPolicyOnlyEmitsTrustedValueUsingVerifiedFieldAndDeduplicates() {
        // Verify generic policy mechanics independently of the sourced label.
        var name="Fixture Provider";
        var policy=new ProviderRucPolicy(Optional.of(name),Optional.of(TAX_ID),true);
        var fields=policy.fields(List.of(new AdditionalField("Note",ESCAPED),new AdditionalField(name,TAX_ID),
                new AdditionalField("RUCProveedorSistema",TAX_ID),new AdditionalField(name,TAX_ID)));
        assertEquals(List.of(new AdditionalField("Note",ESCAPED),new AdditionalField(name,TAX_ID)),fields);
        assertEquals(INVALID_WIRE_DATA,assertThrows(FiscalXmlFailure.class,()->policy.fields(
                List.of(new AdditionalField(name,"0100000000002")))).kind());
        assertEquals(PROVIDER_CONFIGURATION,assertThrows(FiscalXmlFailure.class,()->
                new ProviderRucPolicy(Optional.of(name),Optional.empty(),true).fields(List.of())).kind());
        assertEquals(CONTRACT_UNAVAILABLE,assertThrows(FiscalXmlFailure.class,()->
                new ProviderRucPolicy(Optional.empty(),Optional.of(TAX_ID),true).fields(List.of())).kind());
        assertEquals(INVALID_WIRE_DATA,assertThrows(FiscalXmlFailure.class,()->
                new ProviderRucPolicy(Optional.of(name),Optional.empty(),false).fields(
                        List.of(new AdditionalField(name,TAX_ID)))).kind());
    }

    @Test
    void currentAnnex26UsesExactTrustedProviderFieldFromClasspathPin() throws Exception {
        var official=LocalSchemaRegistry.fromClasspath().providerFieldName();
        assertEquals(Optional.of("RUC Proveedor"),official);
        var policy=new ProviderRucPolicy(official,Optional.of(TAX_ID),true);
        var document=accepted(INVOICE);
        var bytes=new FiscalXmlSerializer(policy).serialize(document,wireFixture(INVOICE));
        var fields=parse(bytes).getElementsByTagName("campoAdicional");
        var labels=new ArrayList<String>();
        for(int i=0;i<fields.getLength();i++){
            var field=(Element)fields.item(i);labels.add(field.getAttribute("nombre"));
            if(field.getAttribute("nombre").equals("RUC Proveedor"))assertEquals(TAX_ID,field.getTextContent());
        }
        assertEquals(1,labels.stream().filter("RUC Proveedor"::equals).count());
        assertFalse(labels.contains("RUCProveedorSistema"));
        assertEquals(INVALID_WIRE_DATA,assertThrows(FiscalXmlFailure.class,()->policy.fields(
                List.of(new AdditionalField("ruc proveedor","0100000000002")))).kind());
    }

    @Test
    void syntheticSchemaFixtureChecksRequiredChildrenTypeVersionAndHash() throws Exception {
        var schema=mechanicsSchema("", "", false);
        var pins=pins(schema,false);
        var registry=registry(pins,Map.of(SCHEMA_RESOURCE,bytes(schema)));
        var good=mechanicsXml("");
        assertEquals(FULL_SCHEMA,registry.validate(INVOICE,"1.1.0",bytes(good),UNSIGNED));
        var failure=assertThrows(FiscalXmlFailure.class,()->registry.validate(INVOICE,"1.1.0",
                bytes(good.replace("<infoFactura>private fixture</infoFactura>","")),UNSIGNED));
        assertEquals(INVALID_XML,failure.kind());
        assertTrue(failure.getMessage().contains("line"));
        assertFalse(failure.getMessage().contains("private fixture"));
        assertEquals(INVALID_XML,assertThrows(FiscalXmlFailure.class,()->registry.validate(INVOICE,"1.1.0",
                bytes(good.replace("1.1.0","2.0.0")),UNSIGNED)).kind());
        assertEquals(INVALID_XML,assertThrows(FiscalXmlFailure.class,()->registry.validate(INVOICE,"1.1.0",
                bytes(good.replace("<codDoc>01","<codDoc>04")),UNSIGNED)).kind());
        assertEquals(UNSUPPORTED_CONTRACT,assertThrows(FiscalXmlFailure.class,()->registry.validate(INVOICE,
                "9.9.9",bytes(good),UNSIGNED)).kind());
        assertEquals(CONTRACT_UNAVAILABLE,assertThrows(FiscalXmlFailure.class,()->registry(new Properties(),Map.of())
                .validate(INVOICE,"1.1.0",bytes(good),UNSIGNED)).kind());
        assertEquals(CONTRACT_UNAVAILABLE,assertThrows(FiscalXmlFailure.class,()->registry(pins,
                Map.of(SCHEMA_RESOURCE,bytes(schema+" "))).validate(INVOICE,"1.1.0",bytes(good),UNSIGNED)).kind());
    }

    @Test
    void requiredSignatureDefersOnlyUnsignedStageWithoutChangingPinnedSchema() throws Exception {
        // Synthetic schema for stage mechanics. It is not the SRI or W3C schema.
        var schema=mechanicsSchema("","",true);
        var registry=registry(pins(schema,true),Map.of(SCHEMA_RESOURCE,bytes(schema)));
        var unsigned=mechanicsXml("");
        assertEquals(DEFERRED_TO_SIGNATURE,registry.validate(INVOICE,"1.1.0",bytes(unsigned),UNSIGNED));
        assertEquals(INVALID_XML,assertThrows(FiscalXmlFailure.class,()->registry.validate(INVOICE,"1.1.0",
                bytes(unsigned),COMPLETE_SCHEMA)).kind());
        var signed=mechanicsXml("<ds:Signature xmlns:ds=\"http://www.w3.org/2000/09/xmldsig#\"/>");
        assertEquals(FULL_SCHEMA,registry.validate(INVOICE,"1.1.0",bytes(signed),SIGNED));
        assertEquals(INVALID_XML,assertThrows(FiscalXmlFailure.class,()->registry.validate(INVOICE,"1.1.0",
                bytes(signed),UNSIGNED)).kind());
    }

    @Test
    void importsMustMatchHashedLocalPinsAndValidationMakesNoExternalFetch() throws Exception {
        String component="""
            <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" targetNamespace="urn:billing:test:component">
              <xs:simpleType name="Label"><xs:restriction base="xs:string"><xs:minLength value="1"/></xs:restriction></xs:simpleType>
            </xs:schema>
            """;
        String header="xmlns:test=\"urn:billing:test:component\"";
        String localImport="<xs:import namespace=\"urn:billing:test:component\" schemaLocation=\"fixture-component.xsd\"/>";
        String schema=mechanicsSchema(header,localImport,false).replace("type=\"xs:string\"","type=\"test:Label\"");
        var pins=pins(schema,false);
        pins.setProperty("imports","fixture");
        pins.setProperty("import.fixture.namespace","urn:billing:test:component");
        pins.setProperty("import.fixture.system-id","fixture-component.xsd");
        pins.setProperty("import.fixture.resource","sri/test/component.xsd");
        pins.setProperty("import.fixture.sha256",hash(bytes(component)));
        var registry=registry(pins,Map.of(SCHEMA_RESOURCE,bytes(schema),"sri/test/component.xsd",bytes(component)));
        assertEquals(FULL_SCHEMA,registry.validate(INVOICE,"1.1.0",bytes(mechanicsXml("")),UNSIGNED));

        var requests=new AtomicInteger();
        var stub=HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(),0),0);
        stub.createContext("/component.xsd",exchange-> {
            requests.incrementAndGet();
            exchange.sendResponseHeaders(200,bytes(component).length);
            try(var out=exchange.getResponseBody()){out.write(bytes(component));}
        });
        stub.start();
        try {
            String uri="http://127.0.0.1:"+stub.getAddress().getPort()+"/component.xsd";
            String remoteSchema=schema.replace("fixture-component.xsd",uri);
            var remote=registry(pins(remoteSchema,false),Map.of(SCHEMA_RESOURCE,bytes(remoteSchema)));
            assertEquals(CONTRACT_UNAVAILABLE,assertThrows(FiscalXmlFailure.class,()->remote.validate(INVOICE,"1.1.0",
                    bytes(mechanicsXml("")),UNSIGNED)).kind());
            String hint=mechanicsXml("").replace("<factura ","<factura xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" "+
                    "xsi:noNamespaceSchemaLocation=\""+uri+"\" ");
            assertEquals(FULL_SCHEMA,registry.validate(INVOICE,"1.1.0",bytes(hint),UNSIGNED));
            assertEquals(0,requests.get(),"Validation uses only pinned local resources.");
        } finally {stub.stop(0);}
    }

    @Test
    void originalW3cSignatureSchemaAndDtdDependenciesCompileThroughLocalPins() throws Exception {
        var loader=FiscalXmlAdapterTest.class.getClassLoader();
        var pins=new Properties();
        try(var stream=loader.getResourceAsStream("sri/schema-pins.properties")) {
            assertNotNull(stream);
            pins.load(new InputStreamReader(stream,StandardCharsets.UTF_8));
        }
        // A test-only wrapper exercises the actual W3C import, not an
        // unofficial replacement for one of the missing SRI document XSDs.
        String schema=mechanicsSchema("xmlns:ds=\"http://www.w3.org/2000/09/xmldsig#\"",
                "<xs:import namespace=\"http://www.w3.org/2000/09/xmldsig#\" schemaLocation=\"xmldsig-core-schema.xsd\"/>",false)
                .replace("<xs:element name=\"infoFactura\" type=\"xs:string\"/>",
                        "<xs:element name=\"infoFactura\" type=\"xs:string\"/><xs:element ref=\"ds:Signature\" minOccurs=\"0\"/>");
        pins.putAll(pins(schema,false));
        var registry=new LocalSchemaRegistry(pins,path->{
            if(SCHEMA_RESOURCE.equals(path))return bytes(schema);
            try(var input=loader.getResourceAsStream(path)){
                if(input==null)throw new FileNotFoundException();return input.readAllBytes();
            }
        });
        assertEquals(FULL_SCHEMA,registry.validate(INVOICE,"1.1.0",bytes(mechanicsXml("")),UNSIGNED));
        var failure=assertThrows(FiscalXmlFailure.class,()->registry.validate(INVOICE,"1.1.0",
                bytes(mechanicsXml("<ds:Signature xmlns:ds=\"http://www.w3.org/2000/09/xmldsig#\"/>")),SIGNED));
        assertEquals(INVALID_XML,failure.kind(),"The original W3C schema still requires its actual Signature children.");
    }

    @Test
    void originalOfficialArchivesAndSixCompleteWireModelsValidateOffline() throws Exception {
        Properties manifest=new Properties();
        try(var stream=FiscalXmlAdapterTest.class.getClassLoader().getResourceAsStream("sri/official-source-manifest.properties")){
            assertNotNull(stream);manifest.load(new InputStreamReader(stream,StandardCharsets.UTF_8));
        }
        var registry=LocalSchemaRegistry.fromClasspath();
        var serializer=new FiscalXmlSerializer(new ProviderRucPolicy(registry.providerFieldName(),Optional.of(TAX_ID),true));
        for(var type:DocumentType.values()){
            String prefix="source."+type.code()+".";
            String version=manifest.getProperty(prefix+"version");
            var definition=SriXmlDefinition.select(type,version);
            String resource=manifest.getProperty(prefix+"archive-resource");
            byte[] archive=classpath(resource);
            assertEquals(manifest.getProperty(prefix+"archive-sha256"),hash(archive));
            Map<String,byte[]> members=new HashMap<>();
            try(var zip=new ZipInputStream(new ByteArrayInputStream(archive),Charset.forName("IBM437"))){
                for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry())
                    if(!entry.isDirectory())members.put(entry.getName(),zip.readAllBytes());
            }
            String schemaMember=manifest.getProperty(prefix+"schema-member");
            byte[] schema=members.get(schemaMember);
            assertNotNull(schema);
            assertEquals(manifest.getProperty(prefix+"schema-sha256"),hash(schema));
            assertArrayEquals(schema,classpath("sri/xsd/fiscal/"+schemaMember.substring(schemaMember.lastIndexOf('/')+1)));
            // The publisher's XML is a generator template with version0
            // and a workstation schema hint. Retain it verbatim; never
            // manufacture a different official example or relax the XSD.
            byte[] example=members.get(manifest.getProperty(prefix+"example-member"));
            assertNotNull(example);assertEquals(manifest.getProperty(prefix+"example-sha256"),hash(example));
            assertEquals("version0",parse(example).getDocumentElement().getAttribute("version"));
            assertEquals(INVALID_XML,assertThrows(FiscalXmlFailure.class,()->registry.validate(type,version,example,UNSIGNED)).kind());

            String name=resource.substring(resource.lastIndexOf('/')+1).replace(".zip",".xml");
            byte[] fixture=classpath("sri/verified-fixtures/"+name);
            assertEquals(FULL_SCHEMA,registry.validate(type,version,fixture,UNSIGNED));
            var raw=parse(fixture).getDocumentElement();
            String dateName=type==DISPATCH_GUIDE?"fechaIniTransporte":"fechaEmision";
            var date=LocalDate.parse(value(raw,dateName),DateTimeFormatter.ofPattern("dd/MM/uuuu",Locale.ROOT));
            var body=new ArrayList<WireElement>();
            var additional=new ArrayList<AdditionalField>();
            for(var element:elements(raw)){
                if(element.getTagName().equals("infoTributaria"))continue;
                if(element.getTagName().equals("infoAdicional")){
                    for(var field:elements(element))additional.add(new AdditionalField(field.getAttribute("nombre"),field.getTextContent()));
                }else body.add(wire(element));
            }
            additional.add(new AdditionalField("Escaped fixture",ESCAPED));
            var doc=accepted(type,date);
            byte[] serialized=serializer.serialize(doc,new WireBody(body,additional));
            assertEquals(FULL_SCHEMA,registry.validate(type,version,serialized,UNSIGNED));
            var generated=parse(serialized).getDocumentElement();
            assertEquals(doc.identity().accessKey(),value(generated,"claveAcceso"));
            assertEquals(ESCAPED,value(generated,"razonSocial"));
            assertEquals(body,elements(generated).stream().filter(e->!Set.of("infoTributaria","infoAdicional").contains(e.getTagName()))
                    .map(FiscalXmlAdapterTest::wire).toList());
            assertEquals(1,elements((Element)generated.getElementsByTagName("infoAdicional").item(0)).stream()
                    .filter(e->"RUC Proveedor".equals(e.getAttribute("nombre"))&&TAX_ID.equals(e.getTextContent())).count());
            String invalid=new String(serialized,StandardCharsets.UTF_8).replaceFirst("<ruc>[^<]+</ruc>","");
            assertEquals(INVALID_XML,assertThrows(FiscalXmlFailure.class,()->registry.validate(type,version,bytes(invalid),UNSIGNED)).kind());
            String wrongVersion=new String(serialized,StandardCharsets.UTF_8).replace("version=\""+version+"\"","version=\"9.9.9\"");
            assertEquals(INVALID_XML,assertThrows(FiscalXmlFailure.class,()->registry.validate(type,version,bytes(wrongVersion),UNSIGNED)).kind());
        }
    }

    private static List<Element> elements(Element parent){
        var list=new ArrayList<Element>();
        for(Node child=parent.getFirstChild();child!=null;child=child.getNextSibling())if(child instanceof Element e)list.add(e);
        return list;
    }
    private static WireElement wire(Element e){
        var attrs=new LinkedHashMap<String,String>();
        var attributes=e.getAttributes();
        for(int i=0;i<attributes.getLength();i++){
            var attr=attributes.item(i);attrs.put(attr.getNodeName(),attr.getNodeValue());
        }
        var children=elements(e);
        return children.isEmpty()?withAttributes(e.getTagName(),attrs,e.getTextContent()):
                new WireElement(e.getTagName(),attrs,null,children.stream().map(FiscalXmlAdapterTest::wire).toList());
    }
    private static byte[] classpath(String path)throws IOException{
        try(var stream=FiscalXmlAdapterTest.class.getClassLoader().getResourceAsStream(path)){
            if(stream==null)throw new FileNotFoundException(path);return stream.readAllBytes();
        }
    }

    private static FiscalDocument accepted(DocumentType type) {return accepted(type,DATE);}
    private static FiscalDocument accepted(DocumentType type,LocalDate date) {
        String version=switch(type){case INVOICE,PURCHASE_SETTLEMENT,CREDIT_NOTE,DISPATCH_GUIDE->"1.1.0";case DEBIT_NOTE->"1.0.0";case WITHHOLDING_CERTIFICATE->"2.0.0";};
        var series=new FiscalSeries(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),TAX_ID,"001","002",type,SriEnvironment.TEST);
        String key=AccessKey.generate(date,type,TAX_ID,SriEnvironment.TEST,"001","002",10,"01234567");
        var identity=new DocumentIdentity(UUID.randomUUID(),series,date,"000000010",key,"01234567",version);
        var snapshot=new FiscalSnapshot(new FiscalSnapshot.IssuerSnapshot(TAX_ID,ESCAPED,"Fixture trade","Cuenca","Fixture site","001",
                "002",true,"123","1",true),Map.of());
        return FiscalDocument.accepted(identity,snapshot,Instant.parse("2025-02-07T12:00:00Z"));
    }

    // Representative ordered bodies for serializer mechanics. Full fiscal
    // mappings and official examples are verified by the corresponding stories.
    private static WireBody wireFixture(DocumentType type) {
        List<WireElement> body=switch(type) {
            case INVOICE->List.of(group("infoFactura",date("fechaEmision",DATE),text("razonSocialComprador",ESCAPED),
                    decimal("importeTotal",new BigDecimal("12.50"),2)),group("detalles",group("detalle",text("descripcion",ESCAPED),
                            decimal("cantidad",BigDecimal.ONE,6),decimal("precioUnitario",new BigDecimal("12.50"),6))));
            case PURCHASE_SETTLEMENT->List.of(group("infoLiquidacionCompra",date("fechaEmision",DATE),
                    text("razonSocialProveedor",ESCAPED)),group("detalles",group("detalle",text("descripcion",ESCAPED))));
            case CREDIT_NOTE->List.of(group("infoNotaCredito",date("fechaEmision",DATE),text("motivo",ESCAPED)),
                    group("detalles",group("detalle",text("descripcion",ESCAPED))));
            case DEBIT_NOTE->List.of(group("infoNotaDebito",date("fechaEmision",DATE)),
                    group("motivos",group("motivo",text("razon",ESCAPED),decimal("valor",BigDecimal.ONE,2))));
            case DISPATCH_GUIDE->List.of(group("infoGuiaRemision",date("fechaIniTransporte",DATE),date("fechaFinTransporte",DATE)),
                    group("destinatarios",group("destinatario",text("razonSocialDestinatario",ESCAPED))));
            case WITHHOLDING_CERTIFICATE->List.of(group("infoCompRetencion",date("fechaEmision",DATE),text("periodoFiscal","02/2025")),
                    group("docsSustento",group("docSustento",text("codSustento","01"))));
        };
        return new WireBody(body,List.of(new AdditionalField("Note",ESCAPED)));
    }

    private static String value(Element e,String tag) {return e.getElementsByTagName(tag).item(0).getTextContent();}
    private static List<String> childNames(Element element) {
        var result=new ArrayList<String>();
        for(Node node=element.getFirstChild();node!=null;node=node.getNextSibling())
            if(node instanceof Element child) result.add(child.getTagName());
        return List.copyOf(result);
    }
    private static Document parse(byte[] bytes) throws Exception {
        var factory=DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
    }
    private static byte[] bytes(String text){return text.getBytes(StandardCharsets.UTF_8);}
    private static String hash(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}

    private static Properties pins(String schema,boolean required)throws Exception {
        var pins=new Properties();
        pins.setProperty("schema.01.1.1.0.resource",SCHEMA_RESOURCE);
        pins.setProperty("schema.01.1.1.0.sha256",hash(bytes(schema)));
        pins.setProperty("schema.01.1.1.0.signature-required",Boolean.toString(required));
        return pins;
    }
    private static LocalSchemaRegistry registry(Properties pins,Map<String,byte[]> resources) {
        return new LocalSchemaRegistry(pins,path->{var content=resources.get(path);if(content==null)throw new FileNotFoundException();return content;});
    }

    private static String mechanicsXml(String signature) {
        return "<factura id=\"comprobante\" version=\"1.1.0\"><infoTributaria><codDoc>01</codDoc></infoTributaria>"+
                "<infoFactura>private fixture</infoFactura>"+signature+"</factura>";
    }

    private static String mechanicsSchema(String namespaces,String imports,boolean required) {
        return """
            <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" %s>
              %s
              <xs:element name="factura"><xs:complexType><xs:sequence>
                <xs:element name="infoTributaria"><xs:complexType><xs:sequence>
                  <xs:element name="codDoc" type="xs:string"/>
                </xs:sequence></xs:complexType></xs:element>
                <xs:element name="infoFactura" type="xs:string"/>
                %s
              </xs:sequence><xs:attribute name="id" type="xs:string" use="required"/>
                <xs:attribute name="version" type="xs:string" use="required"/>
              </xs:complexType></xs:element>
            </xs:schema>
            """.formatted(namespaces,imports,required?
                    "<xs:any namespace=\"http://www.w3.org/2000/09/xmldsig#\" processContents=\"skip\"/>":"");
    }
}
