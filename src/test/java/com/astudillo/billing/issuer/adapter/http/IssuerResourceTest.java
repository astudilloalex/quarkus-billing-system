package com.astudillo.billing.issuer.adapter.http;

import com.astudillo.billing.tenant.adapter.oidc.OidcTokens;
import com.astudillo.billing.tenant.application.TenantRegistry;
import com.astudillo.billing.tenant.domain.Tenant;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

@QuarkusTest
class IssuerResourceTest {
    @Inject TenantRegistry registry;
    UUID a, b;
    String adminA, readerA, adminB;

    @BeforeEach
    void prepare() throws Throwable {
        a = UUID.randomUUID();
        b = UUID.randomUUID();
        VertxContextSupport.subscribeAndAwait(() -> registry.addTenant(new Tenant(a, "Issuer fixture A", true)));
        VertxContextSupport.subscribeAndAwait(() -> registry.addTenant(new Tenant(b, "Issuer fixture B", true)));
        adminA = OidcTokens.token(a, "billing-admin", "valid");
        readerA = OidcTokens.token(a, "billing-reader", "valid");
        adminB = OidcTokens.token(b, "billing-admin", "valid");
    }

    static String body(String taxId) {
        return "{\"taxId\":\"" + taxId + "\",\"legalName\":\"Demo Issuer\",\"headOfficeAddress\":\"Cuenca\"}";
    }

    static ValidatableResponse create(String token, String json) {
        return given().auth().oauth2(token).contentType("application/json").body(json).post("/api/v1/issuers").then();
    }

    @Test
    void createDefaultsLocationScopedUniquenessAndIsolation() {
        var created = create(adminA, body("0190000000001")).statusCode(201)
            .body("taxId", equalTo("0190000000001"), "tenantId", equalTo(a.toString()),
                    "status", equalTo("ACTIVE"), "environment", equalTo("TEST"),
                    "accountingRequired", equalTo(false), "rimpeTaxpayer", equalTo(false),
                    "createdAt", endsWith("Z"), "updatedAt", endsWith("Z")).extract();
        String id = created.path("id"), location = created.header("Location");
        given().auth().oauth2(readerA).get(location).then().statusCode(200).body("id", equalTo(id));
        create(adminA, body("0190000000001")).statusCode(409).body("code", equalTo("ISSUER_TAX_ID_CONFLICT"));
        create(adminB, body("0190000000001")).statusCode(201).body("tenantId", equalTo(b.toString()));
        given().auth().oauth2(adminB).get(location).then().statusCode(404).body("code", equalTo("NOT_FOUND"));
        given().auth().oauth2(adminB).contentType("application/json").body("{\"legalName\":\"Other\"}")
            .patch(location).then().statusCode(404);
        create(adminA, body("0190000000002").replace("}", ",\"tenantId\":\"" + b + "\"}")).statusCode(422);
        create(readerA, body("0190000000002")).statusCode(403);
    }

    @Test
    void patchNullSemanticsDeactivateAndKeyset() {
        String first = create(adminA, body("0190000000001").replace("}", ",\"tradeName\":\"Shop\"}"))
                .statusCode(201).extract().path("id");
        String second = create(adminA, body("0190000000002")).statusCode(201).extract().path("id");
        String third = create(adminA, body("0190000000003")).statusCode(201).extract().path("id");
        var sorted = java.util.stream.Stream.of(first, second, third).sorted().toList();
        var page = given().auth().oauth2(readerA).queryParam("limit", 2).get("/api/v1/issuers").then().statusCode(200)
            .body("items.id", equalTo(sorted.subList(0,2)), "nextCursor", equalTo(sorted.get(1))).extract();
        given().auth().oauth2(readerA).queryParam("limit", 2).queryParam("cursor", page.path("nextCursor").toString())
            .get("/api/v1/issuers").then().statusCode(200)
            .body("items.id", equalTo(sorted.subList(2,3)), "nextCursor", nullValue());
        String path = "/api/v1/issuers/" + first;
        given().auth().oauth2(adminA).contentType("application/json").body("{\"legalName\":\"Changed\",\"tradeName\":null}")
            .patch(path).then().statusCode(200).body("legalName", equalTo("Changed"), "tradeName", nullValue(),
                    "taxId", equalTo("0190000000001"), "headOfficeAddress", equalTo("Cuenca"));
        given().auth().oauth2(readerA).contentType("application/json").body("{\"status\":\"INACTIVE\"}")
            .patch(path).then().statusCode(403);
        given().auth().oauth2(adminA).contentType("application/json").body("{\"status\":\"INACTIVE\"}")
            .patch(path).then().statusCode(200).body("status", equalTo("INACTIVE"));
        given().auth().oauth2(readerA).get(path).then().statusCode(200).body("status", equalTo("INACTIVE"));
        given().auth().oauth2(readerA).get("/api/v1/issuers").then().statusCode(200).body("items.id", not(hasItem(first)));
        given().auth().oauth2(readerA).queryParam("status", "INACTIVE").get("/api/v1/issuers").then()
            .statusCode(200).body("items.id", contains(first));
    }

    @Test
    void generatedContractDocumentsEnglishIssuerOperations() {
        given().accept("application/json").get("/q/openapi").then().statusCode(200)
            .body("paths.'/api/v1/issuers'.post.requestBody.content.'application/json'.schema.'$ref'",
                    equalTo("#/components/schemas/IssuerCreate"))
            .body("components.schemas.IssuerCreate.properties.taxId.pattern", equalTo("^[0-9]{13}$"))
            .body("components.schemas.IssuerView.properties.tenantId.'$ref'", equalTo("#/components/schemas/UUID"))
            .body("components.schemas.UUID.format", equalTo("uuid"))
            .body("paths.'/api/v1/issuers'.get.responses.'200'.content.'application/json'.schema.'$ref'",
                    equalTo("#/components/schemas/IssuerList"))
            .body("paths.'/api/v1/issuers/{issuerId}'.patch.responses.'200'.description", notNullValue());
    }

    @Test
    void validatesFieldsAndImmutableIdentifiers() {
        create(adminA, body("123")).statusCode(422).body("errors[0].field", equalTo("taxId"));
        create(adminA, body("0190000000001").replace("\"0190000000001\"", "190000000001")).statusCode(422);
        create(adminA, body("0190000000001").replace("Demo Issuer", "")).statusCode(422);
        String id = create(adminA, body("0190000000001")).statusCode(201).extract().path("id");
        String path = "/api/v1/issuers/" + id;
        given().auth().oauth2(adminA).contentType("application/json").body("{\"taxId\":\"0190000000002\"}")
            .patch(path).then().statusCode(422);
        given().auth().oauth2(adminA).contentType("application/json").body("{\"legalName\":null}")
            .patch(path).then().statusCode(422).body("errors[0].field", equalTo("legalName"));
        given().auth().oauth2(adminA).queryParam("limit", 101).get("/api/v1/issuers").then().statusCode(422);
        given().auth().oauth2(adminA).get("/api/v1/issuers/not-uuid").then().statusCode(400);
    }
}
