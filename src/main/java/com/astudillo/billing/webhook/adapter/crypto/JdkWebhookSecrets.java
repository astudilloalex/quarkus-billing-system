package com.astudillo.billing.webhook.adapter.crypto;

import com.astudillo.billing.shared.adapter.crypto.ApplicationEncryption;
import com.astudillo.billing.webhook.application.WebhookSecrets;
import com.astudillo.billing.webhook.domain.WebhookSubscription;
import jakarta.enterprise.context.ApplicationScoped;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;

@ApplicationScoped
public class JdkWebhookSecrets implements WebhookSecrets {
    private final ApplicationEncryption encryption;
    private final SecureRandom random=new SecureRandom();
    public JdkWebhookSecrets(ApplicationEncryption encryption){this.encryption=encryption;}
    @Override public Issued issue(UUID tenant,UUID subscription){
        byte[] entropy=new byte[32],nonce=new byte[12],clear=null;
        random.nextBytes(entropy);random.nextBytes(nonce);
        var version=UUID.randomUUID();
        try{
            clear=Base64.getUrlEncoder().withoutPadding().encode(entropy);
            var stored=new WebhookSubscription.EncryptedSecret(version,nonce,
                    encryption.encrypt(nonce,scope(tenant,subscription,version),clear));
            return new Issued(stored,new String(clear,StandardCharsets.UTF_8));
        }catch(Exception failure){throw new IllegalStateException("Webhook secret storage failed.");}
        finally{Arrays.fill(entropy,(byte)0);if(clear!=null)Arrays.fill(clear,(byte)0);}
    }
    @Override public String signature(WebhookSubscription subscription,byte[] payload){
        var meta=subscription.metadata();var secret=subscription.secret();byte[] clear=null;
        try{
            clear=encryption.decrypt(secret.nonce(),scope(meta.tenantId(),meta.id(),secret.version()),secret.ciphertext());
            var mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(clear,"HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(payload));
        }catch(Exception failure){throw new IllegalStateException("Webhook signing secret unavailable.");}
        finally{if(clear!=null)Arrays.fill(clear,(byte)0);}
    }
    private static String scope(UUID tenant,UUID subscription,UUID version){
        return "billing-webhook-v1/"+tenant+"/"+subscription+"/"+version;
    }
}
