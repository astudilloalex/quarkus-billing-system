package com.astudillo.billing.tenant.adapter.oidc;

import io.restassured.RestAssured;
import org.eclipse.microprofile.config.ConfigProvider;
import java.util.UUID;

public final class OidcTokens {
    private OidcTokens() {}

    public static String token(UUID tenant, String role, String variant) {
        String issuer = ConfigProvider.getConfig().getValue("quarkus.oidc.auth-server-url", String.class);
        return RestAssured.given().queryParam("tenant", tenant.toString()).queryParam("role", role)
            .queryParam("variant", variant).get(issuer + "/fixture/token").then()
            .statusCode(200).extract().path("access_token");
    }

    public static String reader() {
        return token(UUID.fromString(LocalOidcServer.DEFAULT_TENANT), "billing-reader", "valid");
    }
}
