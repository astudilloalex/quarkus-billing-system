package com.astudillo.billing.sri.adapter.soap;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import javax.xml.XMLConstants;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Guard for the manually bound SOAP codec. Official WSDL bytes and local
 * imports must match the pinned hashes, operations, SOAP 1.1 action, and
 * wrapper/parameter types. No runtime WSDL or schema network retrieval.
 */
final class SoapContractPins {
    private static final String WSDL_NS="http://schemas.xmlsoap.org/wsdl/";
    private static final String SOAP_BINDING_NS="http://schemas.xmlsoap.org/wsdl/soap/";
    private static final String XSD_NS=XMLConstants.W3C_XML_SCHEMA_NS_URI;
    private static final String INDEX="sri/wsdl-pins.properties";
    private volatile boolean verified;

    @FunctionalInterface interface ResourceSource {byte[] read(String path)throws IOException;}
    private record Pin(String resource,String sha256) {}
    private record ImportPin(String id,String from,String systemId,Pin pin) {}
    private record Loaded(Pin pin,Document document) {}

    boolean verified() {
        if(verified) return true;
        synchronized(this) {
            if(verified) return true;
            verified=verifyClasspath();
            return verified;
        }
    }

    private static boolean verifyClasspath() {
        var loader=SoapContractPins.class.getClassLoader();
        try(var index=loader.getResourceAsStream(INDEX)) {
            if(index==null) return false;
            var pins=new Properties();
            pins.load(new InputStreamReader(index,StandardCharsets.UTF_8));
            return verify(pins,path-> {
                try(var in=loader.getResourceAsStream(path)) {
                    if(in==null) throw new FileNotFoundException();
                    return in.readAllBytes();
                }
            });
        } catch(Exception invalid) {return false;}
    }

    static boolean verify(Properties pins,ResourceSource source) {
        try {
            var imports=new ArrayList<ImportPin>();
            for(String id:pins.getProperty("imports","").split(",")) {
                if(id.isBlank())continue;
                id=id.strip();
                String prefix="import."+id+".";
                imports.add(new ImportPin(id,required(pins,prefix+"from"),required(pins,prefix+"system-id"),pin(pins,prefix)));
            }
            var usedImports=new HashSet<String>();
            for(var operation:SoapOperation.values()) {
                String prefix=operation.operation.name().toLowerCase(Locale.ROOT)+".";
                var graph=new LinkedHashMap<String,Loaded>();
                Pin entry=pin(pins,prefix);
                loadClosure(entry,source,imports,usedImports,graph);
                var root=graph.get(entry.resource()).document().getDocumentElement();
                if(!matches(root,operation,graph.values().stream().map(Loaded::document).toList())) return false;
            }
            return usedImports.equals(new HashSet<>(imports.stream().map(ImportPin::id).toList()));
        } catch(Exception invalid) {return false;}
    }

    private static void loadClosure(Pin pin,ResourceSource source,List<ImportPin> imports,Set<String> used,
                                    Map<String,Loaded> graph)throws Exception {
        var previous=graph.get(pin.resource());
        if(previous!=null) {
            if(!previous.pin().equals(pin))throw new IOException("Conflicting WSDL import pins.");
            return;
        }
        byte[] bytes=source.read(pin.resource());
        if(bytes==null||!pin.sha256().equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))))
            throw new IOException("WSDL resource SHA-256 mismatch.");
        var document=SoapXmlCodec.parse(bytes);
        graph.put(pin.resource(),new Loaded(pin,document));

        var references=new ArrayList<String>();
        for(var node:descendants(document.getDocumentElement(),WSDL_NS,"import"))
            references.add(nonblank(node.getAttribute("location")));
        for(String type:List.of("import","include","redefine")) {
            for(var node:descendants(document.getDocumentElement(),XSD_NS,type)) {
                String location=node.getAttribute("schemaLocation");
                // Namespace-only imports can refer to inline or already pinned
                // schemas. Their namespaces are checked once the graph is loaded.
                if(!location.isBlank())references.add(location);
                else if(!"import".equals(type))throw new IOException("Missing schema include location.");
            }
        }
        for(String reference:references) {
            var matching=imports.stream().filter(p->p.from().equals(pin.resource())&&p.systemId().equals(reference)).toList();
            if(matching.size()!=1)throw new IOException("WSDL dependency is not explicitly pinned.");
            var dependency=matching.getFirst();used.add(dependency.id());
            loadClosure(dependency.pin(),source,imports,used,graph);
        }
    }

    private static boolean matches(Element root,SoapOperation operation,List<Document> graph) {
        if(!WSDL_NS.equals(root.getNamespaceURI())||!"definitions".equals(root.getLocalName())||
                !operation.namespace.equals(root.getAttribute("targetNamespace")))return false;
        boolean declared=false,bound=false;
        for(var d:graph) for(var element:descendants(d.getDocumentElement(),WSDL_NS,"operation")) {
            if(!element.getAttribute("name").equals(operation.method))continue;
            if(element.getParentNode() instanceof Element parent && WSDL_NS.equals(parent.getNamespaceURI())) {
                if("portType".equals(parent.getLocalName()))declared=true;
                if("binding".equals(parent.getLocalName())&&documentLiteral(parent,element)) {
                    for(var soap:descendants(element,SOAP_BINDING_NS,"operation"))
                        if(soap.hasAttribute("soapAction")&&operation.action.equals(soap.getAttribute("soapAction")))bound=true;
                }
            }
        }
        if(!declared||!bound)return false;
        var schemas=graph.stream().flatMap(d->allSchemas(d).stream()).toList();
        var namespaces=new HashSet<>(schemas.stream().map(s->s.getAttribute("targetNamespace")).toList());
        namespaces.add(XSD_NS);
        for(var schema:schemas) for(var imp:descendants(schema,XSD_NS,"import"))
            if(imp.getAttribute("schemaLocation").isBlank()&&!namespaces.contains(imp.getAttribute("namespace")))return false;

        var own=schemas.stream().filter(s->operation.namespace.equals(s.getAttribute("targetNamespace"))).toList();
        var request=global(own,"element",operation.method);
        var response=global(own,"element",operation.responseMethod());
        if(request==null||response==null)return false;
        var requestFields=fields(request,own,operation.namespace);
        var responseFields=fields(response,own,operation.namespace);
        var parameter=requestFields.stream().filter(f->operation.parameter.equals(f.getAttribute("name"))).toList();
        var result=responseFields.stream().filter(f->operation.result.equals(f.getAttribute("name"))).toList();
        String expectedType=operation==SoapOperation.RECEPTION?"base64Binary":"string";
        return parameter.size()==1&&qualifiedValue(parameter.getFirst(),"type",XSD_NS,expectedType)&&result.size()==1;
    }

    private static boolean documentLiteral(Element binding,Element operation) {
        var soapBindings=children(binding,SOAP_BINDING_NS,"binding");
        if(soapBindings.size()!=1||!"document".equals(soapBindings.getFirst().getAttribute("style"))||
                !"http://schemas.xmlsoap.org/soap/http".equals(soapBindings.getFirst().getAttribute("transport")))return false;
        var bodies=descendants(operation,SOAP_BINDING_NS,"body");
        return bodies.size()==2&&bodies.stream().allMatch(body->"literal".equals(body.getAttribute("use")));
    }

    private static List<Element> allSchemas(Document document) {
        Element root=document.getDocumentElement();
        var all=new ArrayList<Element>();
        if(XSD_NS.equals(root.getNamespaceURI())&&"schema".equals(root.getLocalName()))all.add(root);
        all.addAll(descendants(root,XSD_NS,"schema"));
        return all;
    }

    private static Element global(List<Element> schemas,String kind,String name) {
        var matching=schemas.stream().flatMap(s->children(s,XSD_NS,kind).stream())
                .filter(e->name.equals(e.getAttribute("name"))).toList();
        return matching.size()==1?matching.getFirst():null;
    }

    private static List<Element> fields(Element wrapper,List<Element> schemas,String namespace) {
        var inline=children(wrapper,XSD_NS,"complexType");
        Element type=inline.size()==1?inline.getFirst():null;
        if(type==null) {
            String value=wrapper.getAttribute("type");
            String name=localPart(value);
            if(!qualifiedValue(wrapper,"type",namespace,name))return List.of();
            type=global(schemas,"complexType",name);
        }
        return type==null?List.of():descendants(type,XSD_NS,"element");
    }

    private static boolean qualifiedValue(Element context,String attribute,String namespace,String local) {
        String value=context.getAttribute(attribute);
        if(value.isBlank()||!local.equals(localPart(value)))return false;
        int separator=value.indexOf(':');
        String prefix=separator<0?null:value.substring(0,separator);
        return namespace.equals(context.lookupNamespaceURI(prefix));
    }

    private static String localPart(String qname) {
        int separator=qname.indexOf(':');
        return separator<0?qname:qname.substring(separator+1);
    }

    private static List<Element> children(Element parent,String namespace,String name) {
        var list=new ArrayList<Element>();
        for(Node node=parent.getFirstChild();node!=null;node=node.getNextSibling())
            if(node instanceof Element element&&namespace.equals(element.getNamespaceURI())&&name.equals(element.getLocalName()))list.add(element);
        return list;
    }

    private static List<Element> descendants(Element parent,String namespace,String name) {
        var list=new ArrayList<Element>();
        var nodes=parent.getElementsByTagNameNS(namespace,name);
        for(int i=0;i<nodes.getLength();i++)list.add((Element)nodes.item(i));
        return list;
    }

    private static Pin pin(Properties pins,String prefix)throws IOException {
        String resource=required(pins,prefix+"resource"),hash=required(pins,prefix+"sha256");
        if(!resource.startsWith("sri/")||resource.contains("..")||resource.contains("\\")||
                !hash.matches("[0-9a-f]{64}"))throw new IOException("Invalid local WSDL pin.");
        return new Pin(resource,hash);
    }
    private static String required(Properties pins,String property)throws IOException {
        return nonblank(pins.getProperty(property,""));
    }
    private static String nonblank(String value)throws IOException {
        if(value.isBlank())throw new IOException("Missing WSDL contract pin.");
        return value;
    }
}
