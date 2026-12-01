package com.astudillo.billing.location.adapter.http;

import com.astudillo.billing.location.application.LocationRepository;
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
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class LocationResourceTest {
    @Inject TenantRegistry tenants;
    @Inject LocationRepository locations;
    UUID a, b;
    String admin, reader, other;
    String issuer, issuer2;

    @BeforeEach
    void setup() throws Throwable {
        a = UUID.randomUUID(); b = UUID.randomUUID();
        VertxContextSupport.subscribeAndAwait(() -> tenants.addTenant(new Tenant(a, "Locations A", true)));
        VertxContextSupport.subscribeAndAwait(() -> tenants.addTenant(new Tenant(b, "Locations B", true)));
        admin = OidcTokens.token(a, "billing-admin", "valid");
        reader = OidcTokens.token(a, "billing-reader", "valid");
        other = OidcTokens.token(b, "billing-admin", "valid");
        issuer = post(admin, "/api/v1/issuers", "{\"taxId\":\"0190000000001\",\"legalName\":\"Fixture\",\"headOfficeAddress\":\"Cuenca\"}").statusCode(201).extract().path("id");
        issuer2 = post(admin, "/api/v1/issuers", "{\"taxId\":\"0190000000002\",\"legalName\":\"Fixture 2\",\"headOfficeAddress\":\"Cuenca\"}").statusCode(201).extract().path("id");
    }

    static ValidatableResponse post(String token, String path, String json) {
        return given().auth().oauth2(token).contentType("application/json").body(json).post(path).then();
    }
    static ValidatableResponse patch(String token, String path, String json) {
        return given().auth().oauth2(token).contentType("application/json").body(json).patch(path).then();
    }
    String establishments(String issuerId) { return "/api/v1/issuers/" + issuerId + "/establishments"; }
    String points(String establishmentId) { return "/api/v1/establishments/" + establishmentId + "/emission-points"; }

    @Test
    void createReadDuplicatesPaginationAndIsolation() {
        var first = post(admin, establishments(issuer), "{\"code\":\"001\",\"address\":\"Cuenca\"}").statusCode(201)
            .body("issuerId", equalTo(issuer), "code", equalTo("001"), "status", equalTo("ACTIVE")).extract();
        String est = first.path("id"), estUrl = first.header("Location");
        given().auth().oauth2(reader).get(estUrl).then().statusCode(200).body("id", equalTo(est));
        post(admin, establishments(issuer), "{\"code\":\"001\",\"address\":\"Duplicate\"}").statusCode(409);
        String est2 = post(admin, establishments(issuer), "{\"code\":\"003\",\"address\":\"Loja\"}").statusCode(201).extract().path("id");
        post(admin, establishments(issuer2), "{\"code\":\"001\",\"address\":\"Other issuer\"}").statusCode(201);
        var point = post(admin, points(est), "{\"code\":\"002\",\"description\":\"Main counter\"}").statusCode(201)
                .body("code", equalTo("002"), "establishmentId", equalTo(est)).extract();
        String p1 = point.path("id");
        given().auth().oauth2(reader).get(point.header("Location")).then().statusCode(200).body("id", equalTo(p1));
        String p2 = post(admin, points(est), "{\"code\":\"003\"}").statusCode(201).extract().path("id");
        post(admin, points(est), "{\"code\":\"002\"}").statusCode(409);
        post(admin, points(est2), "{\"code\":\"002\"}").statusCode(201);
        var order = java.util.stream.Stream.of(p1,p2).sorted().toList();
        String cursor = given().auth().oauth2(reader).queryParam("limit", 1).get(points(est)).then().statusCode(200)
            .body("items.id", contains(order.get(0)), "nextCursor", equalTo(order.get(0))).extract().path("nextCursor");
        given().auth().oauth2(reader).queryParam("cursor", cursor).queryParam("limit", 1).get(points(est)).then().statusCode(200)
            .body("items.id", contains(order.get(1)), "nextCursor", nullValue());
        given().auth().oauth2(other).get(estUrl).then().statusCode(404);
        given().auth().oauth2(other).get(points(est)).then().statusCode(404);
        given().auth().oauth2(reader).get(establishments(issuer2)+"/"+est).then().statusCode(404);
        given().auth().oauth2(reader).get(points(est2)+"/"+p1).then().statusCode(404);
        given().auth().oauth2(reader).get(points(est)+"/"+UUID.randomUUID()).then().statusCode(404);
        post(reader, points(est), "{\"code\":\"004\"}").statusCode(403);
        post(admin, points(est), "{\"code\":\"1\"}").statusCode(422);
        post(admin, establishments(issuer), "{\"code\":\"A01\",\"address\":\"Bad\"}").statusCode(422);
        patch(admin, points(est)+"/"+p1, "{\"code\":\"010\"}").statusCode(422);
    }

    @Test
    void inactiveAncestryPreservesChildState() throws Throwable {
        String est = post(admin, establishments(issuer), "{\"code\":\"001\",\"address\":\"Cuenca\"}").statusCode(201).extract().path("id");
        String p1 = post(admin, points(est), "{\"code\":\"002\",\"description\":\"Main\"}").statusCode(201).extract().path("id");
        var point = UUID.fromString(p1);
        assertTrue(VertxContextSupport.subscribeAndAwait(() -> locations.resolvePoint(a, point)).orElseThrow().eligible());
        patch(admin, points(est)+"/"+p1, "{\"status\":\"INACTIVE\",\"description\":null}").statusCode(200)
            .body("description", nullValue(), "status", equalTo("INACTIVE"));
        patch(admin, establishments(issuer)+"/"+est, "{\"status\":\"INACTIVE\"}").statusCode(200);
        post(admin, points(est), "{\"code\":\"003\"}").statusCode(409).body("code", equalTo("INACTIVE_PARENT"));
        given().auth().oauth2(reader).get(points(est)+"/"+p1).then().statusCode(200).body("status", equalTo("INACTIVE"));
        patch(admin, establishments(issuer)+"/"+est, "{\"status\":\"ACTIVE\",\"address\":\"New address\"}").statusCode(200);
        assertFalse(VertxContextSupport.subscribeAndAwait(() -> locations.resolvePoint(a, point)).orElseThrow().eligible());
        patch(admin, points(est)+"/"+p1, "{\"status\":\"ACTIVE\"}").statusCode(200);
        patch(admin, "/api/v1/issuers/"+issuer, "{\"status\":\"INACTIVE\"}").statusCode(200);
        assertFalse(VertxContextSupport.subscribeAndAwait(() -> locations.resolvePoint(a, point)).orElseThrow().eligible());
        post(admin, points(est), "{\"code\":\"003\"}").statusCode(409);
        post(admin, establishments(issuer), "{\"code\":\"004\",\"address\":\"New\"}").statusCode(409);
        given().auth().oauth2(reader).get(points(est)+"/"+p1).then().statusCode(200).body("status", equalTo("ACTIVE"));
        assertTrue(VertxContextSupport.subscribeAndAwait(() -> locations.resolvePoint(b, point)).isEmpty());
    }

    @Test
    void generatedOpenApiContainsLocationRoutes() {
        given().accept("application/json").get("/q/openapi").then().statusCode(200)
            .body("paths.'/api/v1/issuers/{issuerId}/establishments'.post.requestBody.content.'application/json'.schema.'$ref'",
                equalTo("#/components/schemas/EstablishmentCreate"))
            .body("paths.'/api/v1/establishments/{establishmentId}/emission-points'.post.requestBody.content.'application/json'.schema.'$ref'",
                equalTo("#/components/schemas/PointCreate"));
    }
}
