import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.math.BigInteger;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;

/**
 * Standalone disposable OIDC/SOAP fixture for the isolated local container recipe.
 * This is not a production identity provider or an SRI emulator/validator.
 */
public final class FixtureServer {
    static final String TENANT="00000000-0000-4000-8000-000000000001";
    static final String AUDIENCE="billing-local-api",KID="local-disposable-rsa";
    static final int LIMIT=8*1024*1024;
    static final Set<String> ROLES=Set.of("billing-admin","billing-writer","billing-reader");
    record Receipt(String xml,OffsetDateTime authorizedAt){}
    final String issuer;
    final KeyPair keys;
    final ConcurrentMap<String,Receipt> receipts=new ConcurrentHashMap<>();
    final AtomicBoolean rejectNext=new AtomicBoolean();
    final AtomicInteger received=new AtomicInteger(),lookedUp=new AtomicInteger();

    FixtureServer(String issuer)throws Exception{
        var uri=URI.create(issuer);
        if(!"http".equals(uri.getScheme())||uri.getHost()==null||uri.getRawQuery()!=null||uri.getRawFragment()!=null||
                uri.getRawUserInfo()!=null||!uri.getRawPath().isEmpty())throw new IllegalArgumentException("Invalid local issuer URL.");
        this.issuer=issuer;
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(2048);keys=generator.generateKeyPair();
    }
    public static void main(String[] args)throws Exception{
        if(!Arrays.equals(args,new String[]{"--disposable-only"}))throw new IllegalArgumentException("Explicit disposable-only mode required.");
        String bind=System.getenv().getOrDefault("BILLING_FIXTURE_BIND","127.0.0.1");
        int port=Integer.parseInt(System.getenv().getOrDefault("BILLING_FIXTURE_PORT","8181"));
        String issuer=System.getenv().getOrDefault("BILLING_FIXTURE_ISSUER","http://127.0.0.1:"+port);
        var fixture=new FixtureServer(issuer);
        var server=HttpServer.create(new InetSocketAddress(bind,port),0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/ready",e->respond(e,200,"application/json","{\"status\":\"UP\"}"));
        server.createContext("/.well-known/openid-configuration",e->respond(e,200,"application/json",
                "{\"issuer\":\""+issuer+"\",\"jwks_uri\":\""+issuer+"/jwks\",\"token_endpoint\":\""+issuer+
                        "/fixture/token\",\"id_token_signing_alg_values_supported\":[\"RS256\"],\"response_types_supported\":[\"token\"],\"subject_types_supported\":[\"public\"]}"));
        server.createContext("/jwks",fixture::jwks);
        server.createContext("/fixture/token",fixture::token);
        server.createContext("/fixture/reject-next",e->{
            if(!"POST".equals(e.getRequestMethod())){respond(e,405,"application/json","{}");return;}
            fixture.rejectNext.set(true);respond(e,200,"application/json","{\"rejectNext\":true}");
        });
        server.createContext("/fixture/counters",e->respond(e,200,"application/json","{\"receptions\":"+fixture.received.get()+
                ",\"lookups\":"+fixture.lookedUp.get()+"}"));
        server.createContext("/receive",fixture::receive);
        server.createContext("/lookup",fixture::lookup);
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(()->server.stop(1)));
        System.out.println("Disposable local identity and SOAP fixtures ready.");
        new CountDownLatch(1).await();
    }
    void jwks(HttpExchange exchange)throws IOException{
        var rsa=(RSAPublicKey)keys.getPublic();
        respond(exchange,200,"application/json","{\"keys\":[{\"kty\":\"RSA\",\"kid\":\""+KID+"\",\"use\":\"sig\",\"alg\":\"RS256\",\"n\":\""+
                unsigned(rsa.getModulus())+"\",\"e\":\""+unsigned(rsa.getPublicExponent())+"\"}]}");
    }
    void token(HttpExchange exchange)throws IOException{
        try{
            if(!"GET".equals(exchange.getRequestMethod()))throw new IllegalArgumentException();
            var query=query(exchange);String tenant=UUID.fromString(query.getOrDefault("tenant",TENANT)).toString();
            String role=query.getOrDefault("role","billing-admin");if(!ROLES.contains(role))throw new IllegalArgumentException();
            long now=Instant.now().getEpochSecond();
            String header="{\"alg\":\"RS256\",\"typ\":\"JWT\",\"kid\":\""+KID+"\"}";
            String body="{\"iss\":\""+issuer+"\",\"aud\":\""+AUDIENCE+"\",\"sub\":\"disposable-local-user\",\"iat\":"+now+
                    ",\"exp\":"+(now+600)+",\"tenant_id\":\""+tenant+"\",\"realm_access\":{\"roles\":[\""+role+"\"]}}";
            String input=b64(header.getBytes(StandardCharsets.UTF_8))+"."+b64(body.getBytes(StandardCharsets.UTF_8));
            var signature=Signature.getInstance("SHA256withRSA");signature.initSign(keys.getPrivate());signature.update(input.getBytes(StandardCharsets.US_ASCII));
            respond(exchange,200,"application/json","{\"access_token\":\""+input+"."+b64(signature.sign())+"\",\"token_type\":\"Bearer\"}");
        }catch(Exception failure){respond(exchange,400,"application/json","{\"error\":\"Invalid fixture request\"}");}
    }
    void receive(HttpExchange exchange)throws IOException{
        try{
            if(!"POST".equals(exchange.getRequestMethod()))throw new IllegalArgumentException();
            var request=parse(read(exchange));
            byte[] xmlBytes=Base64.getDecoder().decode(value(request,"xml"));
            var xml=parse(xmlBytes);String key=value(xml,"claveAcceso");
            if(!key.matches("[0-9]{49}")||!"1".equals(value(xml,"ambiente")))throw new IllegalArgumentException();
            received.incrementAndGet();
            String content;
            if(rejectNext.getAndSet(false))content=refusal(key,"35","Rechazo sintético local");
            else if(receipts.size()>=10000)throw new IllegalStateException();
            else if(receipts.putIfAbsent(key,new Receipt(new String(xmlBytes,StandardCharsets.UTF_8),
                    OffsetDateTime.now(ZoneOffset.ofHours(-5)).truncatedTo(ChronoUnit.MICROS)))!=null)
                content=refusal(key,"43","Clave de acceso registrada (fixture)");
            else content="<estado>RECIBIDA</estado><comprobantes/>";
            soap(exchange,"<r:validarComprobanteResponse xmlns:r=\"http://ec.gob.sri.ws.recepcion\"><RespuestaRecepcionComprobante>"+
                    content+"</RespuestaRecepcionComprobante></r:validarComprobanteResponse>");
        }catch(Exception failure){respond(exchange,400,"text/plain","Invalid local reception fixture.");}
    }
    private static String refusal(String key,String code,String text){
        return "<estado>DEVUELTA</estado><comprobantes><comprobante><claveAcceso>"+key+
                "</claveAcceso><mensajes><mensaje><identificador>"+code+"</identificador><mensaje>"+text+
                "</mensaje><tipo>ERROR</tipo></mensaje></mensajes></comprobante></comprobantes>";
    }
    void lookup(HttpExchange exchange)throws IOException{
        try{
            if(!"POST".equals(exchange.getRequestMethod()))throw new IllegalArgumentException();
            String key=value(parse(read(exchange)),"claveAccesoComprobante");
            if(!key.matches("[0-9]{49}"))throw new IllegalArgumentException();
            lookedUp.incrementAndGet();
            Receipt receipt=receipts.get(key);String record=receipt==null?"":"<autorizacion><estado>AUTORIZADO</estado><numeroAutorizacion>"+key+
                    "</numeroAutorizacion><fechaAutorizacion>"+receipt.authorizedAt()+"</fechaAutorizacion><ambiente>PRUEBAS</ambiente><comprobante><![CDATA["+
                    receipt.xml().replace("]]>","]]]]><![CDATA[>") + "]]></comprobante><mensajes/></autorizacion>";
            soap(exchange,"<a:autorizacionComprobanteResponse xmlns:a=\"http://ec.gob.sri.ws.autorizacion\"><RespuestaAutorizacionComprobante>"+
                    "<claveAccesoConsultada>"+key+"</claveAccesoConsultada><numeroComprobantes>"+(receipt==null?0:1)+
                    "</numeroComprobantes><autorizaciones>"+record+"</autorizaciones></RespuestaAutorizacionComprobante></a:autorizacionComprobanteResponse>");
        }catch(Exception failure){respond(exchange,400,"text/plain","Invalid local authorization fixture.");}
    }
    static byte[] read(HttpExchange exchange)throws IOException{
        byte[] bytes=exchange.getRequestBody().readNBytes(LIMIT+1);if(bytes.length>LIMIT)throw new IOException("Fixture size limit.");return bytes;
    }
    static Document parse(byte[] xml)throws Exception{
        if(xml.length>LIMIT)throw new IllegalArgumentException();
        var factory=DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);factory.setXIncludeAware(false);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
        var builder=factory.newDocumentBuilder();builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler());
        return builder.parse(new ByteArrayInputStream(xml));
    }
    static String value(Document document,String name){
        var values=document.getElementsByTagNameNS("*",name);if(values.getLength()!=1)throw new IllegalArgumentException();
        return values.item(0).getTextContent();
    }
    static void soap(HttpExchange exchange,String body)throws IOException{
        respond(exchange,200,"text/xml; charset=UTF-8","<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body>"+
                body+"</soap:Body></soap:Envelope>");
    }
    static void respond(HttpExchange exchange,int status,String type,String body)throws IOException{
        try(exchange){
            byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type",type);exchange.getResponseHeaders().set("Cache-Control","no-store");
            exchange.sendResponseHeaders(status,bytes.length);try(var out=exchange.getResponseBody()){out.write(bytes);}
        }
    }
    static Map<String,String> query(HttpExchange exchange){
        var result=new HashMap<String,String>();String raw=exchange.getRequestURI().getRawQuery();if(raw==null)return result;
        for(String pair:raw.split("&")){
            String[] parts=pair.split("=",2);if(parts.length!=2)throw new IllegalArgumentException();
            result.put(URLDecoder.decode(parts[0],StandardCharsets.UTF_8),URLDecoder.decode(parts[1],StandardCharsets.UTF_8));
        }
        return result;
    }
    static String unsigned(BigInteger integer){byte[] bytes=integer.toByteArray();return b64(bytes[0]==0?Arrays.copyOfRange(bytes,1,bytes.length):bytes);}
    static String b64(byte[] bytes){return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}
}
