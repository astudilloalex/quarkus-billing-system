package com.astudillo.billing.tenant.adapter.oidc;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CountDownLatch;

/** Disposable loopback-only OIDC/JWKS fixture. No production credentials or private keys are stored. */
public final class LocalOidcServer implements AutoCloseable {
    public static final String AUDIENCE = "billing-local";
    public static final String DEFAULT_TENANT = "00000000-0000-4000-8000-000000000001";
    private static final String KEY_ID = "billing-local-ephemeral";
    private static final Set<String> ROLES = Set.of("billing-reader", "billing-writer", "billing-admin", "none");
    private static final Set<String> VARIANTS = Set.of("valid", "expired", "wrong-audience",
            "wrong-issuer", "invalid-signature", "unsigned", "missing-tenant", "invalid-tenant", "short-lived");
    private final HttpServer server;
    private final KeyPair keys;
    private final KeyPair untrusted;
    private final String issuer;

    private LocalOidcServer(int port) throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keys = generator.generateKeyPair();
        untrusted = generator.generateKeyPair();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        issuer = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/.well-known/openid-configuration", exchange -> json(exchange, 200,
                "{\"issuer\":\"" + issuer + "\",\"jwks_uri\":\"" + issuer + "/jwks\","
                + "\"token_endpoint\":\"" + issuer + "/token\",\"id_token_signing_alg_values_supported\":[\"RS256\"],"
                + "\"response_types_supported\":[\"token\"],\"subject_types_supported\":[\"public\"]}"));
        server.createContext("/jwks", exchange -> {
            var rsa = (RSAPublicKey) keys.getPublic();
            json(exchange, 200, "{\"keys\":[{\"kty\":\"RSA\",\"kid\":\"" + KEY_ID
                    + "\",\"use\":\"sig\",\"alg\":\"RS256\",\"n\":\"" + unsigned(rsa.getModulus())
                    + "\",\"e\":\"" + unsigned(rsa.getPublicExponent()) + "\"}]}");
        });
        server.createContext("/fixture/token", exchange -> {
            try {
                Map<String, String> query = query(exchange);
                String tenant = UUID.fromString(query.getOrDefault("tenant", DEFAULT_TENANT)).toString();
                String role = query.getOrDefault("role", "billing-reader");
                String variant = query.getOrDefault("variant", "valid");
                if (!ROLES.contains(role) || !VARIANTS.contains(variant)) throw new IllegalArgumentException();
                json(exchange, 200, "{\"access_token\":\"" + token(tenant, role, variant) + "\",\"token_type\":\"Bearer\"}");
            } catch (Exception failure) {
                json(exchange, 400, "{\"error\":\"Invalid fixture request\"}");
            }
        });
        server.start();
    }

    public static LocalOidcServer start(int port) throws Exception { return new LocalOidcServer(port); }
    public String issuer() { return issuer; }

    private String token(String tenant, String role, String variant) throws GeneralSecurityException {
        long now = Instant.now().getEpochSecond();
        boolean expired = variant.equals("expired");
        String tokenIssuer = variant.equals("wrong-issuer") ? "http://127.0.0.1:1" : issuer;
        String audience = variant.equals("wrong-audience") ? "not-billing" : AUDIENCE;
        String tenantField = variant.equals("missing-tenant") ? "" : ",\"tenant_id\":\""
                + (variant.equals("invalid-tenant") ? "invalid" : tenant) + "\"";
        String roles = role.equals("none") ? "[]" : "[\"" + role + "\"]";
        String payload = "{\"iss\":\"" + tokenIssuer + "\",\"aud\":\"" + audience
                + "\",\"sub\":\"local-fixture-user\",\"iat\":" + (expired ? now - 1200 : now)
                + ",\"exp\":" + (expired ? now - 600 : now + (variant.equals("short-lived") ? 5 : 600))
                + ",\"realm_access\":{\"roles\":" + roles + "}" + tenantField + "}";
        boolean unsigned = variant.equals("unsigned");
        String header = "{\"alg\":\"" + (unsigned ? "none" : "RS256") + "\",\"typ\":\"JWT\",\"kid\":\"" + KEY_ID + "\"}";
        String input = b64(header.getBytes(StandardCharsets.UTF_8)) + "." + b64(payload.getBytes(StandardCharsets.UTF_8));
        if (unsigned) return input + ".";
        var signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(variant.equals("invalid-signature") ? untrusted.getPrivate() : keys.getPrivate());
        signature.update(input.getBytes(StandardCharsets.US_ASCII));
        return input + "." + b64(signature.sign());
    }

    private static String unsigned(BigInteger integer) {
        byte[] bytes = integer.toByteArray();
        return b64(bytes[0] == 0 ? Arrays.copyOfRange(bytes, 1, bytes.length) : bytes);
    }

    private static String b64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static Map<String, String> query(HttpExchange exchange) {
        Map<String, String> result = new HashMap<>();
        String raw = exchange.getRequestURI().getRawQuery();
        if (raw == null) return result;
        for (String pair : raw.split("&")) {
            var parts = pair.split("=", 2);
            if (parts.length != 2) throw new IllegalArgumentException();
            result.put(URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                    URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
        }
        return result;
    }

    private static void json(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var stream = exchange.getResponseBody()) { stream.write(bytes); }
    }

    @Override
    public void close() { server.stop(0); }

    public static void main(String[] args) throws Exception {
        try (var fixture = start(args.length == 0 ? 9000 : Integer.parseInt(args[0]))) {
            System.out.println("Local synthetic OIDC issuer: " + fixture.issuer());
            new CountDownLatch(1).await();
        }
    }
}
