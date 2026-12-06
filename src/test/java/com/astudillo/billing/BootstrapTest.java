package com.astudillo.billing;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.containsString;

@QuarkusTest
class BootstrapTest {
    @Test
    void exposesLiveness() {
        given().baseUri("http://127.0.0.1").port(org.eclipse.microprofile.config.ConfigProvider.getConfig()
                .getValue("quarkus.management.test-port",Integer.class)).when().get("/q/health/live")
                .then().statusCode(200).body("status", equalTo("UP"));
    }

    @Test
    void exposesOpenApi() {
        given().when().get("/q/openapi")
                .then().statusCode(200).body(containsString("openapi:"));
    }
}
