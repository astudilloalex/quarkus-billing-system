package com.astudillo.billing.email.application;

import io.smallrye.mutiny.Uni;

/** Classify only proven pre-handoff transient failures as safe to replay. */
public interface EmailTransport {
    enum Outcome{ACCEPTED,TRANSIENT_PRE_HANDOFF,PERMANENT,AMBIGUOUS}
    record Payload(String recipient,String messageId,String accessKey,byte[] authorizedXml,byte[] ridePdf){
        public Payload{authorizedXml=authorizedXml.clone();ridePdf=ridePdf.clone();}
        @Override public byte[] authorizedXml(){return authorizedXml.clone();}
        @Override public byte[] ridePdf(){return ridePdf.clone();}
        @Override public String toString(){return "EmailPayload[REDACTED]";}
    }
    Uni<Outcome> send(Payload payload);
}
