package com.astudillo.billing.catalog.adapter.http;

import com.astudillo.billing.catalog.application.CatalogRepository;
import com.astudillo.billing.catalog.application.CatalogService;
import com.astudillo.billing.catalog.domain.CatalogKind;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.tenant.adapter.oidc.OidcTokens;
import com.astudillo.billing.tenant.application.TenantRegistry;
import com.astudillo.billing.tenant.domain.Tenant;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class CatalogResourceTest {
    @Inject TenantRegistry tenants;
    @Inject CatalogService catalog;
    @Inject CatalogRepository repository;
    String token;

    @BeforeEach
    void setup() throws Throwable {
        var tenant = UUID.randomUUID();
        VertxContextSupport.subscribeAndAwait(() -> tenants.addTenant(new Tenant(tenant,"Catalog fixture",true)));
        token = OidcTokens.token(tenant,"billing-admin","valid");
    }

    @Test
    void allCollectionsStablePageAndCodeWidths() {
        for (CatalogKind kind: CatalogKind.values()) {
            var path = "/api/v1/catalogs/"+kind.route();
            var first = given().auth().oauth2(token).queryParam("effectiveOn","2026-02-07").queryParam("limit",1)
                .get(path).then().statusCode(200).body("items.size()",equalTo(1)).extract();
            var repeat = given().auth().oauth2(token).queryParam("effectiveOn","2026-02-07").queryParam("limit",1)
                .get(path).then().statusCode(200).extract();
            assertEquals(first.asString(),repeat.asString());
            String cursor=first.path("nextCursor");
            assertNotNull(cursor);
            given().auth().oauth2(token).queryParam("effectiveOn","2026-02-07").queryParam("limit",1).queryParam("cursor",cursor)
                .get(path).then().statusCode(200).body("items[0].code", not(equalTo(first.path("items[0].code"))));
        }
        given().auth().oauth2(token).get("/api/v1/catalogs/payment-methods").then().statusCode(200)
            .body("items[0].code",equalTo("01"));
        given().auth().oauth2(token).get("/api/v1/catalogs/transfer-reasons").then().statusCode(200)
            .body("items[0].applicationData",equalTo(true));
        given().auth().oauth2(token).queryParam("effectiveOn","2026-02-30").get("/api/v1/catalogs/payment-methods").then().statusCode(400);
        given().auth().oauth2(token).get("/api/v1/catalogs/unknown").then().statusCode(404);
        given().get("/api/v1/catalogs/tax-rates").then().statusCode(401);
        given().auth().oauth2(token).post("/api/v1/catalogs/tax-rates").then().statusCode(405);
        given().accept("application/json").get("/q/openapi").then().statusCode(200)
            .body("components.schemas.EntryView.properties.code.type", equalTo("string"),
                  "paths.'/api/v1/catalogs/{catalog}'.get.responses.'200'.content.'application/json'.schema.'$ref'",
                  equalTo("#/components/schemas/CatalogPage"));
    }

    @Test
    void datedResolverUsesDocumentedPeriodsAndFamily() throws Throwable {
        var historical=VertxContextSupport.subscribeAndAwait(() -> catalog.requireFiscal(CatalogKind.WITHHOLDING_CODES,"6","4580",LocalDate.parse("2022-02-01"),"withholdings[0].withholdingCode"));
        var current=VertxContextSupport.subscribeAndAwait(() -> catalog.requireFiscal(CatalogKind.WITHHOLDING_CODES,"6","4580",LocalDate.parse("2026-02-07"),"withholdings[0].withholdingCode"));
        assertEquals(0,historical.percentage().compareTo(new BigDecimal("4.75")));
        assertEquals(0,current.percentage().compareTo(new BigDecimal("5")));
        assertNotEquals(historical.id(),current.id());
        for (String family: new String[]{"2","6"}) {
            var date=family.equals("2")?LocalDate.parse("2026-02-07"):LocalDate.parse("2023-01-15");
            var error=assertThrows(UseCaseFailure.class,() -> VertxContextSupport.subscribeAndAwait(() ->
                    catalog.requireFiscal(CatalogKind.WITHHOLDING_CODES,family,"4580",date,"supportingDocuments[0].withholdings[0].withholdingCode")));
            assertEquals("CATALOG_CODE_INVALID",error.code());
            assertEquals(UseCaseFailure.Kind.VALIDATION,error.kind());
            assertEquals("supportingDocuments[0].withholdings[0].withholdingCode", error.errors().getFirst().field());
        }
        var zero=VertxContextSupport.subscribeAndAwait(() -> catalog.requireFiscal(CatalogKind.TAX_RATES,"2","0",LocalDate.parse("2026-02-07"),"lines[0].taxes[0].rateCode"));
        var exempt=VertxContextSupport.subscribeAndAwait(() -> catalog.requireFiscal(CatalogKind.TAX_RATES,"2","7",LocalDate.parse("2026-02-07"),"lines[0].taxes[0].rateCode"));
        var out=VertxContextSupport.subscribeAndAwait(() -> catalog.requireFiscal(CatalogKind.TAX_RATES,"2","6",LocalDate.parse("2026-02-07"),"lines[0].taxes[0].rateCode"));
        assertEquals("ZERO_RATE",zero.classification()); assertEquals(0,zero.percentage().compareTo(BigDecimal.ZERO));
        assertEquals("EXEMPT",exempt.classification()); assertNull(exempt.percentage());
        assertEquals("OUT_OF_SCOPE",out.classification()); assertNull(out.percentage());
        assertThrows(UseCaseFailure.class, () -> VertxContextSupport.subscribeAndAwait(() ->
            catalog.requireFiscal(CatalogKind.TRANSFER_REASONS, "", "01", LocalDate.parse("2026-02-07"), "reason")));
        for (String day : List.of("2025-12-31", "2026-01-01", "2026-02-07")) {
            var on = LocalDate.parse(day);
            var entry = VertxContextSupport.subscribeAndAwait(() ->
                    catalog.requireFiscal(CatalogKind.TAX_RATES, "2", "4", on, "rateCode"));
            assertEquals(0, new BigDecimal("15").compareTo(entry.percentage()));
            var page = VertxContextSupport.subscribeAndAwait(() -> catalog.list(CatalogKind.TAX_RATES, on, null, 100));
            assertEquals(1, page.items().stream().filter(it -> it.parentCode().equals("2") && it.code().equals("4")).count());
        }
        assertThrows(UseCaseFailure.class, () -> VertxContextSupport.subscribeAndAwait(() ->
            catalog.requireFiscal(CatalogKind.TAX_RATES, "2", "4", LocalDate.parse("2024-03-31"), "rateCode")));
    }

    @Test
    void incomeAndImportDatesFollowEachPublishedRevision() throws Throwable {
        var income=CatalogKind.WITHHOLDING_CODES;
        checkRate(income,"1","307","2026-02-28","2");
        checkRate(income,"1","307","2026-03-01","3");
        checkRate(income,"1","336","2026-01-01","0.2");
        var imports=CatalogKind.ISD_IMPORT_SUBHEADINGS;
        checkRate(imports,"6","2520200000","2026-05-31","2.5");
        checkRate(imports,"6","1507100000","2026-06-01","2.5");
        checkRate(imports,"6","0303420000","2026-08-01","2.5");
        checkRate(imports,"6","9602001000","2026-08-01","0");
        checkRate(imports,"6","0105110010","2026-12-31","2.5");
        for (var pair:List.of(List.of("2520200000","2026-06-01"),List.of("0303420000","2026-07-31"),
                List.of("0105110010","2026-01-31"),List.of("0105110010","2027-01-01"))) {
            assertThrows(UseCaseFailure.class,()->VertxContextSupport.subscribeAndAwait(()->catalog.requireFiscal(
                    imports,"6",pair.get(0),LocalDate.parse(pair.get(1)),"subheading")));
        }
    }

    private void checkRate(CatalogKind catalogKind,String family,String code,String date,String rate) throws Throwable {
        var entry=VertxContextSupport.subscribeAndAwait(()->catalog.requireFiscal(catalogKind,family,code,LocalDate.parse(date),"code"));
        assertEquals(0,entry.percentage().compareTo(new BigDecimal(rate)));
    }

    @Test
    void mainlandClockAndOldPaymentMethod() throws Throwable {
        var fixed=new CatalogService(repository,Clock.fixed(Instant.parse("2026-12-01T01:30:00Z"),ZoneOffset.UTC));
        assertEquals(LocalDate.parse("2026-11-30"),fixed.today());
        var old=VertxContextSupport.subscribeAndAwait(() -> catalog.list(CatalogKind.PAYMENT_METHODS,LocalDate.parse("2015-01-01"),null,100));
        assertEquals(java.util.List.of("01","15"),old.items().stream().map(e -> e.code()).toList());
    }
}
