package com.astudillo.billing.webhook.adapter.http;

import com.astudillo.billing.webhook.application.WebhookDestinationPolicy;
import io.quarkus.runtime.configuration.ConfigUtils;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.net.URI;
import java.util.*;

/** Exact approved HTTPS destinations, not user-chosen hosts or wildcard patterns. */
@ApplicationScoped
public class ConfiguredWebhookDestinations implements WebhookDestinationPolicy {
    private final Set<URI> approved;
    private final boolean testLoopback;
    public ConfiguredWebhookDestinations(@ConfigProperty(name="billing.webhooks.allowed-urls") Optional<String> list,
            @ConfigProperty(name="billing.webhooks.allow-test-loopback") boolean loopback){
        var values=new HashSet<URI>();
        for(String entry:list.orElse("").split(",")){
            if(entry.isBlank())continue;
            URI uri=URI.create(entry.strip());
            if(!valid(uri)||!"https".equalsIgnoreCase(uri.getScheme()))
                throw new IllegalStateException("Webhook destination configuration must contain exact HTTPS URLs.");
            values.add(uri);
        }
        approved=Set.copyOf(values);testLoopback=loopback&&ConfigUtils.getProfiles().contains("test");
    }
    @Override public boolean allowed(URI uri){
        if(!valid(uri))return false;
        if(testLoopback&&"http".equalsIgnoreCase(uri.getScheme())&&"127.0.0.1".equals(uri.getHost())&&uri.getPort()>0)return true;
        return "https".equalsIgnoreCase(uri.getScheme())&&approved.contains(uri);
    }
    private static boolean valid(URI uri){
        return uri!=null&&uri.isAbsolute()&&!uri.isOpaque()&&uri.getHost()!=null&&uri.getRawUserInfo()==null&&
                uri.getRawFragment()==null&&uri.getRawQuery()==null&&uri.getPort()!=0&&
                uri.toASCIIString().length()<=2048&&uri.normalize().equals(uri);
    }
}
