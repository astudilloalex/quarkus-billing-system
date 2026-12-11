package com.astudillo.billing.webhook.adapter.persistence;

import com.astudillo.billing.webhook.domain.WebhookSubscription;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import jakarta.persistence.*;
import java.net.URI;
import java.time.Instant;
import java.util.*;

@Entity
@Table(name="webhook_subscriptions",schema="billing")
public class WebhookSubscriptionEntity {
    @Id public UUID id;
    @Column(name="tenant_id",updatable=false) public UUID tenantId;
    public String name,url;
    @Column(name="event_types") public String eventTypesJson;
    @Column(name="issuer_id") public UUID issuerId;
    public boolean enabled;
    @Column(name="created_at",updatable=false) public Instant createdAt;
    @Column(name="updated_at") public Instant updatedAt;
    @Column(name="secret_version") public UUID secretVersion;
    @Column(name="secret_nonce") public byte[] secretNonce;
    @Column(name="secret_ciphertext") public byte[] secretCiphertext;
    protected WebhookSubscriptionEntity(){}
    WebhookSubscriptionEntity(WebhookSubscription subscription,ObjectMapper json){
        var meta=subscription.metadata();id=meta.id();tenantId=meta.tenantId();createdAt=meta.createdAt();
        apply(subscription,json);
    }
    void apply(WebhookSubscription subscription,ObjectMapper json){
        var meta=subscription.metadata();var secret=subscription.secret();
        name=meta.name();url=meta.url().toASCIIString();issuerId=meta.issuerId();enabled=meta.enabled();updatedAt=meta.updatedAt();
        try{eventTypesJson=json.writeValueAsString(meta.eventTypes());}
        catch(Exception failure){throw new IllegalStateException("Webhook filters could not be encoded.");}
        secretVersion=secret.version();secretNonce=secret.nonce();secretCiphertext=secret.ciphertext();
    }
    WebhookSubscription.Metadata metadata(ObjectMapper json){
        try{return new WebhookSubscription.Metadata(id,tenantId,name,URI.create(url),
                json.readValue(eventTypesJson,new TypeReference<List<String>>(){}),issuerId,enabled,createdAt,updatedAt);}
        catch(Exception failure){throw new IllegalStateException("Webhook configuration unavailable.");}
    }
    WebhookSubscription toDomain(ObjectMapper json){
        return new WebhookSubscription(metadata(json),new WebhookSubscription.EncryptedSecret(secretVersion,secretNonce,secretCiphertext));
    }
}
