package com.astudillo.billing.sri.adapter.soap;

import com.astudillo.billing.shared.domain.SriEnvironment;
import com.astudillo.billing.sri.application.SriGateway;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;

@ApplicationScoped
public class SriSoapGateway implements SriGateway,AutoCloseable {
    private final SriSoapClient client;
    private final SoapContractPins pins=new SoapContractPins();

    public SriSoapGateway(
            @ConfigProperty(name="billing.sri.reception.test-url") URI receptionTest,
            @ConfigProperty(name="billing.sri.reception.production-url") URI receptionProduction,
            @ConfigProperty(name="billing.sri.authorization.test-url") URI authorizationTest,
            @ConfigProperty(name="billing.sri.authorization.production-url") URI authorizationProduction,
            @ConfigProperty(name="billing.sri.reception.connect-timeout") Duration receptionConnect,
            @ConfigProperty(name="billing.sri.reception.read-timeout") Duration receptionRead,
            @ConfigProperty(name="billing.sri.authorization.connect-timeout") Duration authorizationConnect,
            @ConfigProperty(name="billing.sri.authorization.read-timeout") Duration authorizationRead,
            @ConfigProperty(name="billing.sri.max-response-bytes") int maxResponse) {
        this.client=new SriSoapClient(new SoapSettings(
                new SoapSettings.Service(receptionTest,receptionProduction,receptionConnect,receptionRead),
                new SoapSettings.Service(authorizationTest,authorizationProduction,authorizationConnect,authorizationRead),maxResponse));
    }

    @Override public Uni<ReceptionOutcome> receive(SriEnvironment environment,String accessKey,byte[] signedXml) {
        byte[] copy=signedXml==null?null:signedXml.clone();
        return VertxContextSupport.executeBlocking(()-> pins.verified() ?
                client.receive(environment,accessKey,copy):unavailable(Operation.RECEPTION));
    }

    @Override public Uni<AuthorizationOutcome> authorize(SriEnvironment environment,String accessKey) {
        return VertxContextSupport.executeBlocking(()-> pins.verified() ?
                client.authorize(environment,accessKey):unavailable(Operation.AUTHORIZATION));
    }

    private static Failure unavailable(Operation operation) {
        return new Failure(operation,FailureKind.CONTRACT_UNAVAILABLE,false,null,"The official local SRI WSDL pins are unavailable or inconsistent.");
    }

    @PreDestroy @Override public void close() {
        try {client.close();}
        catch(IOException ignored) { /* No fiscal data in shutdown logs. */ }
    }
}
