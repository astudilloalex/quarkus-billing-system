package com.astudillo.billing.sri.adapter.soap;

import com.astudillo.billing.numbering.domain.AccessKey;
import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.shared.domain.SriEnvironment;
import com.astudillo.billing.sri.application.SriGateway.*;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.w3c.dom.Element;
import static com.astudillo.billing.shared.domain.SriEnvironment.*;
import static org.junit.jupiter.api.Assertions.*;

class SriSoapClientTest {
    private static final String TEST_KEY=key(TEST,1), OTHER_KEY=key(TEST,2), PRODUCTION_KEY=key(PRODUCTION,1);
    private static final String TEXT="Café & libros <edición>";
    private static final Duration CONNECT=Duration.ofSeconds(2), READ=Duration.ofSeconds(2);

    private HttpServer stub;
    private ExecutorService serverExecutor;
    private SriSoapClient client;
    private final BlockingQueue<Captured> requestLog=new LinkedBlockingQueue<>();
    private final AtomicInteger hits=new AtomicInteger();
    private volatile Responder responder;

    @FunctionalInterface interface Responder {void respond(HttpExchange exchange)throws Exception;}
    record Captured(String path,String method,String contentType,String action,byte[] body) {}

    @BeforeEach void start()throws Exception {
        stub=HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0),0);
        serverExecutor=Executors.newVirtualThreadPerTaskExecutor();
        stub.setExecutor(serverExecutor);
        stub.createContext("/",exchange->{
            try {
                hits.incrementAndGet();
                requestLog.add(new Captured(exchange.getRequestURI().getPath(),exchange.getRequestMethod(),
                        exchange.getRequestHeaders().getFirst("Content-Type"),exchange.getRequestHeaders().getFirst("SOAPAction"),
                        exchange.getRequestBody().readAllBytes()));
                responder.respond(exchange);
            } catch(Exception ignored) { /* A timed-out test client may have already disconnected. */ }
            finally {exchange.close();}
        });
        stub.start();
        client=newClient(READ);
    }

    @AfterEach void close()throws Exception {
        if(client!=null)client.close();
        stub.stop(0);
        serverExecutor.shutdownNow();
        serverExecutor.awaitTermination(3,TimeUnit.SECONDS);
    }

    @Test void receptionEncodesStoredBytesExactlyOnceAndRoutesByEnvironment()throws Exception {
        byte[] xml=bytes(receipt(TEST_KEY,"1"));
        reply(200,reception("<estado>RECIBIDA</estado><comprobantes/>"));
        var reply=assertInstanceOf(ReceptionReply.class,client.receive(TEST,TEST_KEY,xml));
        assertEquals(ReceptionStatus.RECEIVED,reply.status());
        assertEquals("RECIBIDA",reply.originalStatus());
        assertEquals(TEST_KEY,reply.requestedKey());
        assertTrue(reply.records().isEmpty());
        var request=oneRequest("/test-reception",SoapOperation.RECEPTION);
        assertArrayEquals(xml,Base64.getDecoder().decode(request));

        byte[] productionXml=bytes(receipt(PRODUCTION_KEY,"2"));
        var prod=assertInstanceOf(ReceptionReply.class,client.receive(PRODUCTION,PRODUCTION_KEY,productionXml));
        assertEquals(ReceptionStatus.RECEIVED,prod.status());
        assertArrayEquals(productionXml,Base64.getDecoder().decode(oneRequest("/production-reception",SoapOperation.RECEPTION)));
        assertEquals(2,hits.get());
    }

    @Test void returnedReplyKeepsMessagesFromEveryReceiptRecord()throws Exception {
        reply(200,reception("""
            <estado>DEVUELTA</estado><comprobantes>
            <comprobante><claveAcceso>%s</claveAcceso><mensajes>
              <mensaje><identificador>043</identificador><mensaje>Café &amp; libros</mensaje><informacionAdicional>&lt;detalle&gt;</informacionAdicional><tipo>ERROR</tipo></mensaje>
              <mensaje><identificador>60</identificador><mensaje>Prueba</mensaje><tipo>ADVERTENCIA</tipo></mensaje>
            </mensajes></comprobante>
            <comprobante><claveAcceso>%s</claveAcceso><mensajes>
              <mensaje><identificador>70</identificador><mensaje>Otro registro</mensaje><tipo>ERROR</tipo></mensaje>
            </mensajes></comprobante></comprobantes>
            """.formatted(TEST_KEY,OTHER_KEY)));
        var result=assertInstanceOf(ReceptionReply.class,client.receive(TEST,TEST_KEY,bytes(receipt(TEST_KEY,"1"))));
        assertEquals(ReceptionStatus.RETURNED,result.status());
        assertEquals("DEVUELTA",result.originalStatus());
        assertEquals(List.of(TEST_KEY,OTHER_KEY),result.records().stream().map(ReceiptRecord::accessKey).toList());
        assertEquals(List.of("043","60","70"),result.allMessages().stream().map(m->m.code()).toList());
        assertEquals("Café & libros",result.allMessages().getFirst().message());
        assertEquals("<detalle>",result.allMessages().getFirst().additionalInformation());
        assertEquals("ERROR",result.allMessages().getFirst().type());
        assertEquals("RECEPTION",result.allMessages().getFirst().origin());
        oneRequest("/test-reception",SoapOperation.RECEPTION);
        assertEquals(1,hits.get());
    }

    @Test void lookupZeroRecordAndFinalRecordsPreserveOriginalReceiptAndOffset()throws Exception {
        reply(200,authorization(TEST_KEY,0,""));
        var pending=assertInstanceOf(AuthorizationReply.class,client.authorize(TEST,TEST_KEY));
        assertEquals(TEST_KEY,pending.queriedKey());
        assertEquals(0,pending.reportedCount());assertTrue(pending.records().isEmpty());
        assertEquals(TEST_KEY,oneRequest("/test-authorization",SoapOperation.AUTHORIZATION));

        String receipt=receipt(TEST_KEY,"1");
        reply(200,authorization(TEST_KEY,1,record("AUTORIZADO",TEST_KEY,receipt)));
        var accepted=assertInstanceOf(AuthorizationReply.class,client.authorize(TEST,TEST_KEY));
        var approved=accepted.records().getFirst();
        assertEquals(AuthorizationStatus.AUTHORIZED,approved.status());assertEquals("AUTORIZADO",approved.originalStatus());
        assertEquals(TEST_KEY,approved.number());
        assertEquals(OffsetDateTime.parse("2025-02-07T12:34:56.123-05:00"),approved.authorizedAt());
        assertEquals("2025-02-07T12:34:56.123-05:00",approved.originalAuthorizationTime());
        assertEquals("PRUEBAS",approved.originalEnvironment());assertEquals(TEST,approved.environment());
        assertEquals(receipt,approved.embeddedReceipt());
        assertEquals(new ReceiptIdentity(TEST_KEY,"1"),approved.receiptIdentity());
        assertEquals(TEXT,approved.messages().getFirst().message());
        var raw=SoapXmlCodec.parse(approved.authorizationElement()).getDocumentElement();
        assertEquals("autorizacion",raw.getLocalName());
        assertEquals(receipt,raw.getElementsByTagName("comprobante").item(0).getTextContent());
        assertEquals("AUTORIZADO",raw.getElementsByTagName("estado").item(0).getTextContent());
        oneRequest("/test-authorization",SoapOperation.AUTHORIZATION);

        reply(200,authorization(TEST_KEY,1,record("NO AUTORIZADO","",receipt)));
        var rejected=assertInstanceOf(AuthorizationReply.class,client.authorize(TEST,TEST_KEY)).records().getFirst();
        assertEquals(AuthorizationStatus.NOT_AUTHORIZED,rejected.status());
        assertEquals("NO AUTORIZADO",rejected.originalStatus());
        assertEquals(TEST_KEY,rejected.receiptIdentity().accessKey());
        oneRequest("/test-authorization",SoapOperation.AUTHORIZATION);
        reply(200,authorization(PRODUCTION_KEY,0,""));
        var production=assertInstanceOf(AuthorizationReply.class,client.authorize(PRODUCTION,PRODUCTION_KEY));
        assertEquals(PRODUCTION_KEY,production.queriedKey());
        assertEquals(PRODUCTION_KEY,oneRequest("/production-authorization",SoapOperation.AUTHORIZATION));
        assertEquals(4,hits.get());
    }

    @Test void mixedRecordsAndIdentityDisagreementsAreRetainedWithoutFirstRecordSelection()throws Exception {
        reply(200,authorization(TEST_KEY,4,record("NO AUTORIZADO","",receipt(TEST_KEY,"1"))+
                record("AUTORIZADO",OTHER_KEY,receipt(OTHER_KEY,"1"))+
                record("EN PROCESO","",receipt(TEST_KEY,"1"))+
                "<autorizacion><estado>UNEXPECTED STATUS</estado><fechaAutorizacion>2025-02-07T12:00:00</fechaAutorizacion>"+
                "<ambiente>UNKNOWN</ambiente><comprobante>not fiscal xml</comprobante></autorizacion>"));
        var reply=assertInstanceOf(AuthorizationReply.class,client.authorize(TEST,TEST_KEY));
        assertEquals(TEST_KEY,reply.requestedKey());
        assertEquals(TEST_KEY,reply.queriedKey());
        assertEquals(4,reply.reportedCount());
        assertEquals(List.of(AuthorizationStatus.NOT_AUTHORIZED,AuthorizationStatus.AUTHORIZED,AuthorizationStatus.PENDING,
                        AuthorizationStatus.UNKNOWN),reply.records().stream().map(AuthorizationRecord::status).toList());
        assertEquals(OTHER_KEY,reply.records().get(1).receiptIdentity().accessKey());
        var unknown=reply.records().getLast();
        assertEquals("UNEXPECTED STATUS",unknown.originalStatus());assertNull(unknown.authorizedAt());
        assertEquals("2025-02-07T12:00:00",unknown.originalAuthorizationTime());
        assertNull(unknown.environment());assertNull(unknown.receiptIdentity());
        oneRequest("/test-authorization",SoapOperation.AUTHORIZATION);
        assertEquals(1,hits.get());
    }

    @Test void malformedUnrecognizedFaultAndHttpStatusAreNotFiscalRejection()throws Exception {
        reply(500,envelope("<soap:Fault><faultcode>soap:Server</faultcode><faultstring>Fixture fault</faultstring></soap:Fault>"));
        assertFailure(FailureKind.SOAP_FAULT,true,500,client.receive(TEST,TEST_KEY,bytes(receipt(TEST_KEY,"1"))));
        oneRequest("/test-reception",SoapOperation.RECEPTION);

        reply(200,"<soap:Envelope");
        assertFailure(FailureKind.MALFORMED_RESPONSE,true,200,client.receive(TEST,TEST_KEY,bytes(receipt(TEST_KEY,"1"))));
        oneRequest("/test-reception",SoapOperation.RECEPTION);

        reply(200,reception("<estado>UNKNOWN</estado>"));
        assertFailure(FailureKind.UNRECOGNIZED_RESPONSE,true,200,client.receive(TEST,TEST_KEY,bytes(receipt(TEST_KEY,"1"))));
        oneRequest("/test-reception",SoapOperation.RECEPTION);

        reply(503,"Service unavailable");
        assertFailure(FailureKind.HTTP_STATUS,true,503,client.receive(TEST,TEST_KEY,bytes(receipt(TEST_KEY,"1"))));
        oneRequest("/test-reception",SoapOperation.RECEPTION);

        reply(200,authorization(TEST_KEY,1,""));
        assertFailure(FailureKind.UNRECOGNIZED_RESPONSE,false,200,client.authorize(TEST,TEST_KEY));
        oneRequest("/test-authorization",SoapOperation.AUTHORIZATION);
        assertEquals(5,hits.get());
    }

    @Test void readTimeoutAndLostResponseShouldNeverCauseAnImplicitReceptionReplay()throws Exception {
        var release=new CountDownLatch(1);
        responder=exchange->{release.await(3,TimeUnit.SECONDS);send(exchange,200,reception("<estado>RECIBIDA</estado>"));};
        try(var shortClient=newClient(Duration.ofMillis(250))) {
            var failed=assertInstanceOf(Failure.class,shortClient.receive(TEST,TEST_KEY,bytes(receipt(TEST_KEY,"1"))));
            assertEquals(FailureKind.READ_TIMEOUT,failed.kind());assertTrue(failed.receptionMayHaveHappened());
            oneRequest("/test-reception",SoapOperation.RECEPTION);
            assertEquals(1,hits.get());
        } finally {release.countDown();}

        // Receive the complete request, then close without a response. This is
        // transport uncertainty, not a known fiscal refusal or permission to resend.
        responder=HttpExchange::close;
        var lost=assertInstanceOf(Failure.class,client.receive(TEST,TEST_KEY,bytes(receipt(TEST_KEY,"1"))));
        assertEquals(FailureKind.TRANSPORT_FAILURE,lost.kind());
        assertTrue(lost.receptionMayHaveHappened());
        oneRequest("/test-reception",SoapOperation.RECEPTION);
        assertEquals(2,hits.get(),"No retry may retransmit a received request.");

        var lookup=assertInstanceOf(Failure.class,client.authorize(TEST,TEST_KEY));
        assertEquals(FailureKind.TRANSPORT_FAILURE,lookup.kind());
        assertFalse(lookup.receptionMayHaveHappened());
        oneRequest("/test-authorization",SoapOperation.AUTHORIZATION);
        assertEquals(3,hits.get());
    }

    @Test void environmentAndReceiptIdentityMismatchNeverReachTheNetwork() {
        assertFailure(FailureKind.INVALID_REQUEST,false,null,client.receive(PRODUCTION,TEST_KEY,bytes(receipt(TEST_KEY,"1"))));
        assertFailure(FailureKind.INVALID_REQUEST,false,null,client.receive(TEST,TEST_KEY,bytes(receipt(OTHER_KEY,"1"))));
        assertFailure(FailureKind.INVALID_REQUEST,false,null,client.receive(TEST,TEST_KEY,bytes(receipt(TEST_KEY,"2"))));
        assertFailure(FailureKind.INVALID_REQUEST,false,null,client.authorize(TEST,PRODUCTION_KEY));
        assertFailure(FailureKind.INVALID_REQUEST,false,null,client.authorize(TEST,"123"));
        assertEquals(0,hits.get());
    }

    @Test void redirectsAndOversizeResponsesDoNotTriggerAnotherRequest()throws Exception {
        responder=exchange->{
            exchange.getResponseHeaders().set("Location",uri("/unexpected-replay").toString());
            send(exchange,302,"Redirected");
        };
        assertFailure(FailureKind.HTTP_STATUS,true,302,client.receive(TEST,TEST_KEY,bytes(receipt(TEST_KEY,"1"))));
        oneRequest("/test-reception",SoapOperation.RECEPTION);
        assertEquals(1,hits.get());
        reply(200,"x".repeat(1024*1024+1));
        assertFailure(FailureKind.RESPONSE_TOO_LARGE,true,200,client.receive(TEST,TEST_KEY,bytes(receipt(TEST_KEY,"1"))));
        oneRequest("/test-reception",SoapOperation.RECEPTION);
        assertEquals(2,hits.get());
    }

    private SriSoapClient newClient(Duration read) {
        return new SriSoapClient(new SoapSettings(
                new SoapSettings.Service(uri("/test-reception"),uri("/production-reception"),CONNECT,read),
                new SoapSettings.Service(uri("/test-authorization"),uri("/production-authorization"),CONNECT,read),1024*1024));
    }

    private URI uri(String path){return URI.create("http://127.0.0.1:"+stub.getAddress().getPort()+path);}

    private void reply(int status,String body){responder=exchange->send(exchange,status,body);}
    private static void send(HttpExchange exchange,int status,String body)throws IOException {
        byte[] bytes=bytes(body);
        exchange.getResponseHeaders().set("Content-Type","text/xml; charset=UTF-8");
        exchange.sendResponseHeaders(status,bytes.length);
        try(var out=exchange.getResponseBody()){out.write(bytes);}
    }

    private String oneRequest(String path,SoapOperation operation)throws Exception {
        var captured=requestLog.poll(3,TimeUnit.SECONDS);
        assertNotNull(captured);
        assertEquals(path,captured.path());assertEquals("POST",captured.method());
        assertTrue(captured.contentType().toLowerCase(Locale.ROOT).contains("text/xml"));
        assertTrue(captured.contentType().toLowerCase(Locale.ROOT).contains("utf-8"));
        assertEquals("\"\"",captured.action());
        var root=SoapXmlCodec.parse(captured.body()).getDocumentElement();
        assertEquals(SoapXmlCodec.SOAP_NS,root.getNamespaceURI());
        var method=(Element)root.getElementsByTagNameNS(operation.namespace,operation.method).item(0);
        assertNotNull(method);
        var parameter=(Element)method.getElementsByTagName(operation.parameter).item(0);
        assertNotNull(parameter);assertNull(parameter.getNamespaceURI());
        assertTrue(requestLog.isEmpty(),"Exactly one request is pending for this invocation.");
        return parameter.getTextContent();
    }

    private static void assertFailure(FailureKind kind,boolean uncertain,Integer code,Object outcome) {
        var failure=assertInstanceOf(Failure.class,outcome);
        assertEquals(kind,failure.kind());assertEquals(uncertain,failure.receptionMayHaveHappened());assertEquals(code,failure.httpStatus());
    }

    private static String key(SriEnvironment environment,int sequence) {
        return AccessKey.generate(LocalDate.of(2025,2,7),DocumentType.INVOICE,"0100000000001",environment,
                "001","002",sequence,"01234567");
    }
    private static String receipt(String key,String environment) {
        // Synthetic signed-document-shaped bytes (the signature is a fixture,
        // not a cryptographically generated certificate/signature).
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><factura id=\"comprobante\" version=\"1.1.0\">"+
                "<infoTributaria><ambiente>"+environment+"</ambiente><claveAcceso>"+key+"</claveAcceso></infoTributaria>"+
                "<infoFactura><razonSocialComprador>Café &amp; libros &lt;edición&gt;</razonSocialComprador></infoFactura>"+
                "<ds:Signature xmlns:ds=\"http://www.w3.org/2000/09/xmldsig#\"/></factura>";
    }
    private static String envelope(String body){return "<soap:Envelope xmlns:soap=\""+SoapXmlCodec.SOAP_NS+"\"><soap:Body>"+body+"</soap:Body></soap:Envelope>";}
    private static String reception(String body){return envelope("<r:validarComprobanteResponse xmlns:r=\""+SoapOperation.RECEPTION.namespace+"\">"+
            "<RespuestaRecepcionComprobante>"+body+"</RespuestaRecepcionComprobante></r:validarComprobanteResponse>");}
    private static String authorization(String queried,int count,String records){return envelope("<a:autorizacionComprobanteResponse xmlns:a=\""+
            SoapOperation.AUTHORIZATION.namespace+"\"><RespuestaAutorizacionComprobante><claveAccesoConsultada>"+queried+
            "</claveAccesoConsultada><numeroComprobantes>"+count+"</numeroComprobantes><autorizaciones>"+records+
            "</autorizaciones></RespuestaAutorizacionComprobante></a:autorizacionComprobanteResponse>");}
    private static String record(String status,String number,String receipt) {
        return "<autorizacion><estado>"+status+"</estado>"+(number.isEmpty()?"":"<numeroAutorizacion>"+number+"</numeroAutorizacion>")+
                "<fechaAutorizacion>2025-02-07T12:34:56.123-05:00</fechaAutorizacion><ambiente>PRUEBAS</ambiente>"+
                "<comprobante><![CDATA["+receipt+"]]></comprobante><mensajes><mensaje><identificador>60</identificador>"+
                "<mensaje>Café &amp; libros &lt;edición&gt;</mensaje><tipo>ADVERTENCIA</tipo></mensaje></mensajes></autorizacion>";
    }
    private static byte[] bytes(String value){return value.getBytes(StandardCharsets.UTF_8);}
}
