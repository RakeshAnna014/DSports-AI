package com.dsports.catalog;

import com.dsports.DSportsApplication;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.BodyInserters;
import org.testcontainers.containers.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Bulk add from a CSV file over real HTTP on the whole application with a throwaway PostgreSQL: the template, the check-only report,
 * a commit that creates every row as an invisible audited draft, all-or-nothing on any problem, and refusal of bad files and wrong roles.
 */
@Tag("integration")
@SpringBootTest(classes = DSportsApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "app.ground.expiry-initial-delay=PT24H", "app.orders.expiry-initial-delay=PT24H", "app.outbox.initial-delay=PT24H", "app.media.cleanup-initial-delay=PT24H"})
class BulkProductHttpIntegrationTest {

    private static final String PASSWORD = "Sup3rSecret!pass";
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.r2dbc.url", () -> "r2dbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getFirstMappedPort() + "/" + POSTGRES.getDatabaseName());
        registry.add("spring.r2dbc.username", POSTGRES::getUsername);
        registry.add("spring.r2dbc.password", POSTGRES::getPassword);
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
    }

    @Autowired private WebTestClient web;
    @Autowired private DatabaseClient db;

    private record Account(UUID id, String email, String token) {
    }

    private Account register(String prefix) {
        var email = prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        web.post().uri("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("email", email, "password", PASSWORD, "firstName", "Test", "lastName", prefix)).exchange().expectStatus().isCreated();
        return login(email);
    }

    private Account login(String email) {
        @SuppressWarnings("unchecked")
        Map<String, Object> body = web.post().uri("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("email", email, "password", PASSWORD)).exchange().expectStatus().isOk().expectBody(Map.class).returnResult().getResponseBody();
        return new Account(UUID.fromString((String) body.get("userId")), email, (String) body.get("accessToken"));
    }

    private Account manager() {
        var account = register("bulk-manager");
        db.sql("INSERT INTO customer_roles (customer_id, role) VALUES (:id, 'CATALOG_MANAGER')").bind("id", account.id()).fetch().rowsUpdated().block();
        return login(account.email());
    }

    private WebTestClient.ResponseSpec call(Account who, HttpMethod method, String uri) {
        return web.method(method).uri(uri).headers(h -> h.setBearerAuth(who.token())).exchange();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> json(WebTestClient.ResponseSpec response) {
        return response.expectBody(Map.class).returnResult().getResponseBody();
    }

    private WebTestClient.ResponseSpec bulk(Account who, String csv, boolean commit) {
        var parts = new MultipartBodyBuilder();
        parts.part("file", new ByteArrayResource(csv.getBytes(StandardCharsets.UTF_8))).filename("products.csv").contentType(MediaType.parseMediaType("text/csv"));
        return web.post().uri(b -> b.path("/api/admin/catalog/products/bulk").queryParam("commit", commit).build()).headers(h -> h.setBearerAuth(who.token()))
            .body(BodyInserters.fromMultipartData(parts.build())).exchange();
    }

    private String first(String table) {
        return db.sql("SELECT name FROM " + table + " WHERE status = 'ACTIVE' ORDER BY name LIMIT 1").map((r, m) -> r.get("name", String.class)).one().block();
    }

    private static final String HEADER = "name,description,sport,category,brand,selling_price,mrp,starting_stock,variant_label,sku,search_words\r\n";

    /** Three good rows, plus any extra rows. */
    private String csvOf(String tag, String... extraRows) {
        var sport = first("sports");
        var category = first("categories");
        var brand = first("brands");
        var good = IntStream.rangeClosed(1, 3)
            .mapToObj(n -> "\"Bulk Item " + n + " " + tag + "\",\"Nice, solid\"," + sport + "," + category + "," + brand + ",100,120," + (n * 4) + ",,BULK-" + tag + "-" + n + ",bulk; test\r\n")
            .collect(Collectors.joining());
        return HEADER + good + String.join("", extraRows);
    }

    private long productCount(String tag) {
        return db.sql("SELECT count(*) AS n FROM products WHERE name LIKE :p").bind("p", "Bulk Item % " + tag).map((r, m) -> r.get("n", Long.class)).one().block();
    }

    @Test
    void theTemplateDownloadsAsAUtf8CsvWithEveryColumnAndOnlyForProductStaff() {
        var manager = manager();
        var body = call(manager, HttpMethod.GET, "/api/admin/catalog/products/bulk/template").expectStatus().isOk()
            .expectHeader().contentTypeCompatibleWith("text/csv")
            .expectHeader().value("Content-Disposition", v -> assertThat(v).contains("attachment").contains("dsports-products-template.csv"))
            .expectHeader().valueEquals("X-Content-Type-Options", "nosniff").expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(new String(body, StandardCharsets.UTF_8)).startsWith("﻿" + HEADER.trim());
        web.get().uri("/api/admin/catalog/products/bulk/template").exchange().expectStatus().isUnauthorized();
        call(register("customer"), HttpMethod.GET, "/api/admin/catalog/products/bulk/template").expectStatus().isForbidden();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aCleanFileOnlyCheckedCreatesNothingAndACommitMakesEveryRowAnInvisibleAuditedDraft() {
        var manager = manager();
        var tag = UUID.randomUUID().toString().substring(0, 8);
        var csv = csvOf(tag);

        var checked = json(bulk(manager, csv, false).expectStatus().isOk());
        assertThat(checked).containsEntry("committed", false).containsEntry("created", 0).containsEntry("okRows", 3).containsEntry("problemRows", 0);
        assertThat(productCount(tag)).isZero();

        var done = json(bulk(manager, csv, true).expectStatus().isOk());
        assertThat(done).containsEntry("committed", true).containsEntry("created", 3);
        var rows = (List<Map<String, Object>>) done.get("rows");
        assertThat(rows).extracting(r -> r.get("status")).containsOnly("CREATED");
        assertThat(productCount(tag)).isEqualTo(3);

        var id = (String) rows.get(1).get("productId");
        web.get().uri("/api/catalog/products/" + id).exchange().expectStatus().isNotFound();       // a draft: customers cannot see it
        var stock = db.sql("SELECT available_quantity FROM inventory WHERE product_id = :id").bind("id", UUID.fromString(id)).map((r, m) -> r.get("available_quantity", Integer.class)).one().block();
        assertThat(stock).isEqualTo(8);
        var tags = (List<String>) json(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + id + "/tags").expectStatus().isOk()).get("tags");
        assertThat(tags).containsExactly("bulk", "test");
        var history = call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + id + "/history").expectStatus().isOk().expectBodyList(Map.class).returnResult().getResponseBody();
        assertThat(history.stream().map(h -> String.valueOf(h.get("action"))).toList()).contains("CREATED", "PRICE_CHANGED", "STARTING_STOCK_SET", "TAGS_CHANGED");
        assertThat(history).allSatisfy(h -> assertThat(h.get("actorId")).isEqualTo(manager.id().toString()));
        var status = db.sql("SELECT status FROM products WHERE id = :id").bind("id", UUID.fromString(id)).map((r, m) -> r.get("status", String.class)).one().block();
        assertThat(status).isEqualTo("DRAFT");

        // The same file again: the SKUs now exist, so every row is reported and nothing more is created.
        var again = json(bulk(manager, csv, true).expectStatus().isOk());
        assertThat(again).containsEntry("committed", false).containsEntry("created", 0).containsEntry("problemRows", 3);
        assertThat(productCount(tag)).isEqualTo(3);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aFileWithAnyProblemCreatesNothingAndEveryProblemIsReportedByRow() {
        var manager = manager();
        var tag = UUID.randomUUID().toString().substring(0, 8);
        var csv = csvOf(tag, "\"Bulk Item 4 " + tag + "\",,Curling,Bat,NoSuchBrand,abc,10,5,,,\r\n");

        var report = json(bulk(manager, csv, true).expectStatus().isOk());
        assertThat(report).containsEntry("committed", false).containsEntry("created", 0).containsEntry("okRows", 3).containsEntry("problemRows", 1);
        var rows = (List<Map<String, Object>>) report.get("rows");
        var bad = rows.get(3);
        assertThat(bad).containsEntry("row", 5).containsEntry("status", "PROBLEM");
        assertThat(bad.get("problems").toString()).contains("sport: \"Curling\" is not in the catalogue").contains("brand: \"NoSuchBrand\"").contains("selling_price: \"abc\" is not a price");
        assertThat(rows.subList(0, 3)).extracting(r -> r.get("status")).containsOnly("OK");
        assertThat(productCount(tag)).isZero();                       // the three good rows were not created either: all or nothing
    }

    @Test
    void badFilesAreExplainedNeverAServerErrorAndWrongRolesAreRefused() {
        var manager = manager();
        assertThat(json(bulk(manager, "", false).expectStatus().isOk()).get("fileProblems").toString()).contains("empty");
        assertThat(json(bulk(manager, "PK\u0003\u0004\u0000\u0000", false).expectStatus().isOk()).get("fileProblems").toString()).contains("does not look like a CSV");
        assertThat(json(bulk(manager, "hello,world\r\n1,2\r\n", false).expectStatus().isOk()).get("fileProblems").toString()).contains("\"name\"");
        bulk(manager, "name\r\n" + "x".repeat(1024 * 1024 + 10), false).expectStatus().value(code -> assertThat(code).isIn(200, 413));
        bulk(register("customer"), csvOf("zz"), true).expectStatus().isForbidden();
        web.post().uri("/api/admin/catalog/products/bulk").exchange().expectStatus().isUnauthorized();
    }
}
