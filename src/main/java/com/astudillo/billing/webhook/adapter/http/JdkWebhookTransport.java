package com.astudillo.billing.webhook.adapter.http;

import com.astudillo.billing.event.domain.DocumentEvent;
import com.astudillo.billing.webhook.application.*;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;

/** One bounded POST, no redirects, no response-body collection or logging. */
@ApplicationScoped
public class JdkWebhookTransport implements WebhookTransport {
    private final WebhookDestinationPolicy policy;
    private final HttpClient client;
    private final Duration timeout;
    public JdkWebhookTransport(WebhookDestinationPolicy policy,
            @ConfigProperty(name="billing.webhooks.connect-timeout") Duration connect,
            @ConfigProperty(name="billing.webhooks.request-timeout") Duration timeout){
        if(connect.isZero()||connect.isNegative()||timeout.isZero()||timeout.isNegative()||
                connect.compareTo(Duration.ofSeconds(30))>0||timeout.compareTo(Duration.ofSeconds(30))>0)
            throw new IllegalStateException("Webhook deadlines must be positive and at most 30 seconds.");
        this.policy=policy;this.timeout=timeout;
        this.client=HttpClient.newBuilder().connectTimeout(connect).followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1).build();
    }
    @Override public Uni<Result> post(URI url,DocumentEvent event,int attempt,String signature){
        return VertxContextSupport.executeBlocking(()->{
            if(!policy.allowed(url))return new Result(null,false);
            try{
                var request=HttpRequest.newBuilder(url).timeout(timeout)
                        .header("Content-Type","application/json")
                        .header("X-Webhook-Event",event.type()).header("X-Webhook-Id",event.id().toString())
                        .header("X-Webhook-Attempt",Integer.toString(attempt)).header("X-Webhook-Signature",signature)
                        .POST(HttpRequest.BodyPublishers.ofByteArray(event.payload())).build();
                var response=client.send(request,HttpResponse.BodyHandlers.ofInputStream());
                int code=response.statusCode();
                try{response.body().close();}catch(IOException ignored){ /* The HTTP outcome is already known. */ }
                return new Result(code,code==408||code==429||code>=500&&code<=599);
            }catch(InterruptedException failure){Thread.currentThread().interrupt();return new Result(null,true);}
            catch(IOException failure){return new Result(null,true);}
            catch(RuntimeException failure){return new Result(null,false);}
        });
    }
}
