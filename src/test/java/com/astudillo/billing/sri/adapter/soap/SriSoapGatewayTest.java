package com.astudillo.billing.sri.adapter.soap;

import com.astudillo.billing.shared.domain.SriEnvironment;
import com.astudillo.billing.sri.application.SriGateway.*;
import com.sun.net.httpserver.HttpServer;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;
import java.net.*;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import static com.astudillo.billing.sri.adapter.soap.OfficialSoapContractTest.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class SriSoapGatewayTest {
    @Test void reactiveGatewayUsesOfficialPinsAndOnlyConfiguredLoopbackAddresses()throws Throwable {
        var reception=new AtomicReference<byte[]>();
        var lookup=new AtomicReference<byte[]>();
        var receptionHits=new AtomicInteger();
        var lookupHits=new AtomicInteger();
        var stub=HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0),0);
        stub.createContext("/receive",exchange->{
            receptionHits.incrementAndGet();
            reception.set(exchange.getRequestBody().readAllBytes());
            byte[] body=bytes(envelope("<r:validarComprobanteResponse xmlns:r=\""+SoapOperation.RECEPTION.namespace+"\">"+
                    "<RespuestaRecepcionComprobante><estado>RECIBIDA</estado><comprobantes/></RespuestaRecepcionComprobante></r:validarComprobanteResponse>"));
            exchange.sendResponseHeaders(200,body.length);
            try(var out=exchange.getResponseBody()){out.write(body);}
        });
        stub.createContext("/authorize",exchange->{
            lookupHits.incrementAndGet();
            lookup.set(exchange.getRequestBody().readAllBytes());
            byte[] body=bytes(envelope("<a:autorizacionComprobanteResponse xmlns:a=\""+SoapOperation.AUTHORIZATION.namespace+"\">"+
                    "<RespuestaAutorizacionComprobante><claveAccesoConsultada>"+KEY+"</claveAccesoConsultada>"+
                    "<numeroComprobantes>0</numeroComprobantes><autorizaciones/></RespuestaAutorizacionComprobante></a:autorizacionComprobanteResponse>"));
            exchange.sendResponseHeaders(200,body.length);
            try(var out=exchange.getResponseBody()){out.write(body);}
        });
        stub.start();
        URI receive=URI.create("http://127.0.0.1:"+stub.getAddress().getPort()+"/receive");
        URI authorize=URI.create("http://127.0.0.1:"+stub.getAddress().getPort()+"/authorize");
        Duration timeout=Duration.ofSeconds(2);
        var gateway=new SriSoapGateway(receive,receive,authorize,authorize,timeout,timeout,timeout,timeout,1024*1024);
        try {
            var receipt=bytes(receipt());
            var accepted=assertInstanceOf(ReceptionReply.class,VertxContextSupport.subscribeAndAwait(
                    ()->gateway.receive(SriEnvironment.TEST,KEY,receipt)));
            assertEquals(ReceptionStatus.RECEIVED,accepted.status());
            var pending=assertInstanceOf(AuthorizationReply.class,VertxContextSupport.subscribeAndAwait(
                    ()->gateway.authorize(SriEnvironment.TEST,KEY)));
            assertEquals(0,pending.reportedCount());
            assertEquals(1,receptionHits.get());assertEquals(1,lookupHits.get());
            String param=SoapXmlCodec.parse(reception.get()).getElementsByTagName("xml").item(0).getTextContent();
            assertArrayEquals(receipt,Base64.getDecoder().decode(param));
            assertEquals(KEY,SoapXmlCodec.parse(lookup.get()).getElementsByTagName("claveAccesoComprobante").item(0).getTextContent());
        } finally {gateway.close();stub.stop(0);}
    }
}
