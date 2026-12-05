package com.astudillo.billing.webhook.application;

import com.astudillo.billing.webhook.domain.WebhookSubscription;
import java.util.UUID;

public interface WebhookSecrets {
    record Issued(WebhookSubscription.EncryptedSecret encrypted,String secret){
        @Override public String toString(){return "Issued[REDACTED]";}
    }
    Issued issue(UUID tenant,UUID subscription);
    String signature(WebhookSubscription subscription,byte[] payload);
}
