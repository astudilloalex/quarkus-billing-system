package com.astudillo.billing.shared.adapter.http;

import io.quarkus.test.junit.QuarkusTest;
import com.astudillo.billing.tenant.adapter.oidc.OidcTokens;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

@QuarkusTest
class ErrorContractTest {
    @Test
    void malformedJsonIs400() {
        given().auth().oauth2(OidcTokens.reader()).contentType("application/json").body("{")
            .post("/api/v1/test-errors").then().statusCode(400)
            .contentType("application/problem+json").body("code", equalTo("MALFORMED_REQUEST"));
    }

    @Test
    void mismatchedJsonIs400() {
        given().auth().oauth2(OidcTokens.reader()).contentType("application/json").body("{\"legalName\":{}}")
            .post("/api/v1/test-errors").then().statusCode(400)
            .contentType("application/problem+json").body("code", equalTo("MALFORMED_REQUEST"));
    }

    @Test
    void fieldViolationIs422() {
        given().auth().oauth2(OidcTokens.reader()).contentType("application/json").body("{}")
            .post("/api/v1/test-errors").then().statusCode(422)
            .contentType("application/problem+json")
            .body("type", equalTo("about:blank"), "code", equalTo("VALIDATION_FAILED"),
                  "errors[0].field", equalTo("legalName"), "status", equalTo(422),
                  "instance", equalTo("/api/v1/test-errors"));
    }

    @Test
    void malformedParametersAre400() {
        given().auth().oauth2(OidcTokens.reader()).get("/api/v1/test-errors/not-a-uuid").then().statusCode(400)
            .contentType("application/problem+json").body("code", equalTo("MALFORMED_REQUEST"));
        given().auth().oauth2(OidcTokens.reader()).queryParam("limit", "oops")
            .get("/api/v1/test-errors/00000000-0000-0000-0000-000000000001")
            .then().statusCode(400).body("code", equalTo("MALFORMED_REQUEST"));
    }

    @Test
    void unexpectedFailureIsGenericAndAuthenticationRetainsChallenge() {
        given().auth().oauth2(OidcTokens.reader()).get("/api/v1/test-errors/unexpected").then().statusCode(500)
            .body("code", equalTo("INTERNAL_ERROR")).body(not(containsString("confidential")));
        given().auth().oauth2(OidcTokens.reader()).get("/api/v1/test-errors/authentication").then().statusCode(401)
            .header("WWW-Authenticate", equalTo("Bearer realm=\"billing\""))
            .contentType("application/problem+json").body("code", equalTo("UNAUTHENTICATED"));
    }

    @Test
    void openApiDocumentsProblem() {
        given().accept("application/json").get("/q/openapi").then().statusCode(200)
            .body("components.schemas.Problem.properties.code.type", equalTo("string"))
            .body("components.schemas.FieldError.properties.field.type", equalTo("string"))
            .body("components.responses.ValidationFailure.content.'application/problem+json'.example.status", equalTo(422));
    }
}
