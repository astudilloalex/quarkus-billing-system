package com.astudillo.billing.tenant.adapter.oidc;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.util.Map;

public final class LocalOidcResource implements QuarkusTestResourceLifecycleManager {
    private LocalOidcServer server;

    @Override
    public Map<String, String> start() {
        try {
            server = LocalOidcServer.start(0);
            byte[] encryptionKey = new byte[32];
            new java.security.SecureRandom().nextBytes(encryptionKey);
            return Map.of("billing.certificate.encryption-key", java.util.Base64.getEncoder().encodeToString(encryptionKey),
                    "quarkus.oidc.auth-server-url", server.issuer(),
                    "quarkus.oidc.token.issuer", server.issuer(),
                    "quarkus.oidc.client-id", LocalOidcServer.AUDIENCE,
                    "quarkus.oidc.token.audience", LocalOidcServer.AUDIENCE);
        } catch (Exception failure) {
            throw new IllegalStateException("Cannot start local OIDC fixture", failure);
        }
    }

    @Override
    public void stop() {
        if (server != null) server.close();
    }
}
