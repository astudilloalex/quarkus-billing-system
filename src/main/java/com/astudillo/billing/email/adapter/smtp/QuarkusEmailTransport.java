package com.astudillo.billing.email.adapter.smtp;

import com.astudillo.billing.email.application.EmailTransport;
import io.quarkus.mailer.Mail;
import io.quarkus.mailer.reactive.ReactiveMailer;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.time.Duration;

/** One SMTP submission with a stable MIME Message-ID; no transport-level replay. */
@ApplicationScoped
public class QuarkusEmailTransport implements EmailTransport {
    private final ReactiveMailer mailer;
    private final Duration timeout;

    public QuarkusEmailTransport(ReactiveMailer mailer,
            @ConfigProperty(name="billing.email.handoff-timeout") Duration timeout) {
        if(timeout.isNegative()||timeout.isZero())throw new IllegalArgumentException("Invalid email handoff timeout.");
        this.mailer=mailer;this.timeout=timeout;
    }

    @Override public Uni<Outcome> send(Payload payload){
        return Uni.createFrom().deferred(()->{
            var mail=Mail.withText(payload.recipient(),"Authorized electronic document",
                            "The authorized electronic document and its printed representation are attached.")
                    .addHeader("Message-ID",payload.messageId())
                    .addAttachment(payload.accessKey()+".xml",payload.authorizedXml(),"application/xml")
                    .addAttachment(payload.accessKey()+".pdf",payload.ridePdf(),"application/pdf");
            return mailer.send(mail).replaceWith(Outcome.ACCEPTED);
        }).ifNoItem().after(timeout).fail()
                .onFailure().recoverWithItem(QuarkusEmailTransport::classify);
    }

    /**
     * Connections are not reused. A typed connection-establishment failure
     * cannot have handed off the message. All other failures (including a
     * timeout, generic I/O, or unphased SMTP reply) are treated conservatively.
     * Never classify a failure from its server-supplied text or log that text.
     */
    public static Outcome classify(Throwable failure){
        for(Throwable cause=failure;cause!=null;cause=cause.getCause()){
            if(cause instanceof ConnectException||cause instanceof UnknownHostException)
                return Outcome.TRANSIENT_PRE_HANDOFF;
            if(cause.getCause()==cause)break;
        }
        return Outcome.AMBIGUOUS;
    }
}
