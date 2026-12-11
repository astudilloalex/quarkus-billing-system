package com.astudillo.billing.tenant.adapter.oidc;

import com.astudillo.billing.tenant.application.TenantRegistry;
import com.astudillo.billing.tenant.domain.Tenant;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

@QuarkusTest
@QuarkusTestResource(LocalOidcResource.class)
class OidcAccessTest {
    @Inject TenantRegistry registry;
    private UUID a, b, inactive;

    @BeforeEach
    void tenants() throws Throwable {
        a = UUID.randomUUID();
        b = UUID.randomUUID();
        inactive = UUID.randomUUID();
        VertxContextSupport.subscribeAndAwait(() -> registry.addTenant(new Tenant(a, "Tenant A", true)));
        VertxContextSupport.subscribeAndAwait(() -> registry.addTenant(new Tenant(b, "Tenant B", true)));
        VertxContextSupport.subscribeAndAwait(() -> registry.addTenant(new Tenant(inactive, "Inactive", false)));
    }

    @Test
    void actualOidcRejectsMissingUnsignedExpiredWrongIssuerAudienceAndSignature() {
        given().get("/api/v1/test-access/read").then().statusCode(401)
                .header("WWW-Authenticate", startsWith("Bearer"))
                .contentType("application/problem+json").body("code", equalTo("UNAUTHENTICATED"));
        for (String variant : new String[]{"unsigned", "expired", "wrong-audience", "wrong-issuer", "invalid-signature"}) {
            given().auth().oauth2(OidcTokens.token(a, "billing-reader", variant))
                .get("/api/v1/test-access/read").then().statusCode(401)
                .header("WWW-Authenticate", startsWith("Bearer"))
                .contentType("application/problem+json").body("code", equalTo("UNAUTHENTICATED"));
        }
    }

    @Test
    void verifiedButDisallowedIdentitiesAreForbidden() {
        for (String variant : new String[]{"missing-tenant", "invalid-tenant"}) {
            given().auth().oauth2(OidcTokens.token(a, "billing-reader", variant))
                .get("/api/v1/test-access/read").then().statusCode(403)
                .body("code", equalTo("TENANT_ACCESS_DENIED"));
        }
        for (UUID tenant : new UUID[]{inactive, UUID.randomUUID()}) {
            given().auth().oauth2(OidcTokens.token(tenant, "billing-reader", "valid"))
                .get("/api/v1/test-access/read").then().statusCode(403)
                .body("code", equalTo("TENANT_ACCESS_DENIED"));
        }
        given().auth().oauth2(OidcTokens.token(a, "none", "valid"))
            .get("/api/v1/test-access/read").then().statusCode(403).body("code", equalTo("FORBIDDEN"));
    }

    @Test
    void roleMatrixAndTenantOverride() {
        for (String role : new String[]{"billing-reader", "billing-writer", "billing-admin"}) {
            String token = OidcTokens.token(a, role, "valid");
            given().auth().oauth2(token).header("X-Tenant-Id", b.toString()).queryParam("tenantId", b.toString())
                .get("/api/v1/test-access/read").then().statusCode(200)
                .body("tenantId", equalTo(a.toString()), "subject", equalTo("local-fixture-user"));
            var command = given().auth().oauth2(token).contentType("application/json")
                .body("{\"tenantId\":\"" + b + "\"}").post("/api/v1/test-access/command").then();
            if (role.equals("billing-reader")) command.statusCode(403);
            else command.statusCode(200).body("tenantId", equalTo(a.toString()));
            given().auth().oauth2(token).get("/api/v1/test-access/configuration").then()
                .statusCode(role.equals("billing-admin") ? 200 : 403);
            given().auth().oauth2(token).header("X-Tenant-Id", b.toString())
                .get("/api/v1/test-access/tenant/" + b).then().statusCode(404).body("code", equalTo("NOT_FOUND"));
            given().auth().oauth2(token).get("/api/v1/test-access/tenant/" + UUID.randomUUID())
                .then().statusCode(404).body("code", equalTo("NOT_FOUND"));
        }
        given().auth().oauth2(OidcTokens.token(b, "billing-reader", "valid"))
            .get("/api/v1/test-access/tenant/" + b).then().statusCode(200).body("tenantId", equalTo(b.toString()));
    }
}
