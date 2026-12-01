package com.astudillo.billing.tenant.adapter.oidc;

import io.quarkus.runtime.StartupEvent;
import io.quarkus.runtime.configuration.ConfigUtils;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.net.URI;

@ApplicationScoped
public class OidcIssuerPolicy {
    @ConfigProperty(name = "quarkus.oidc.auth-server-url")
    String issuer;

    void verify(@Observes StartupEvent ignored) {
        URI uri = URI.create(issuer);
        boolean local = ConfigUtils.getProfiles().stream()
                .anyMatch(profile -> profile.equals("dev") || profile.equals("test") || profile.equals("local"));
        boolean https = "https".equalsIgnoreCase(uri.getScheme());
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || (!https && !(local && "http".equalsIgnoreCase(uri.getScheme())))) {
            throw new IllegalStateException("Configure a trusted HTTPS OIDC issuer (HTTP is allowed only in explicit local profiles).");
        }
    }
}
