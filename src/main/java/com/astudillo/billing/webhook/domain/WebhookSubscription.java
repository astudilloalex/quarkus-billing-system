package com.astudillo.billing.webhook.domain;

import java.net.URI;
import java.time.Instant;
import java.util.*;

public record WebhookSubscription(Metadata metadata,EncryptedSecret secret){
    public static final Set<String> EVENT_TYPES=Set.of("document.queued","document.processing","document.received",
            "document.authorized","document.rejected","document.review-required","document.cancelled");
    public record Metadata(UUID id,UUID tenantId,String name,URI url,List<String> eventTypes,UUID issuerId,
                           boolean enabled,Instant createdAt,Instant updatedAt){
        public Metadata{eventTypes=List.copyOf(eventTypes);}
    }
    public record EncryptedSecret(UUID version,byte[] nonce,byte[] ciphertext){
        public EncryptedSecret{nonce=nonce.clone();ciphertext=ciphertext.clone();}
        @Override public byte[] nonce(){return nonce.clone();}
        @Override public byte[] ciphertext(){return ciphertext.clone();}
    }
}
