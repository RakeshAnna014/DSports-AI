package com.dsports.catalog;

import com.dsports.DSportsApplication;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A catalog manager over real HTTP with real authentication, on the whole application against a throwaway PostgreSQL:
 * can manage products (and every change is audited with who, what, before and after), cannot touch anything else
 * (sports/categories/brands changes, payments and refunds, orders, inventory, prices, role grants, outbox), and customers get nothing.
 */
@Tag("integration")
@SpringBootTest(classes = DSportsApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "app.ground.expiry-initial-delay=PT24H", "app.orders.expiry-initial-delay=PT24H", "app.outbox.initial-delay=PT24H"})
class CatalogManagerHttpIntegrationTest {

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

    private Account withRole(String prefix, String role) {
        var account = register(prefix);
        db.sql("INSERT INTO customer_roles (customer_id, role) VALUES (:id, :role)").bind("id", account.id()).bind("role", role).fetch().rowsUpdated().block();
        return login(account.email());
    }

    private UUID first(String table) {
        return db.sql("SELECT id FROM " + table + " LIMIT 1").map((r, m) -> r.get("id", UUID.class)).one().block();
    }

    private WebTestClient.ResponseSpec call(Account who, HttpMethod method, String uri, Object body) {
        var spec = web.method(method).uri(uri).headers(h -> h.setBearerAuth(who.token()));
        return (body == null ? spec : spec.contentType(MediaType.APPLICATION_JSON).bodyValue(body)).exchange();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> json(WebTestClient.ResponseSpec response) {
        return response.expectBody(Map.class).returnResult().getResponseBody();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> jsonList(WebTestClient.ResponseSpec response) {
        return response.expectBodyList(Map.class).returnResult().getResponseBody().stream().map(m -> (Map<String, Object>) m).toList();
    }

    private Map<String, Object> productBody(String sku, String name, String slug) {
        return Map.of("sku", sku, "name", name, "slug", slug, "description", "Made of English willow",
            "brandId", first("brands"), "categoryId", first("categories"), "sportId", first("sports"));
    }

    @Test
    void aCatalogManagerManagesProductsAndEveryChangeIsAuditedWhileCustomersGetNothing() {
        var manager = withRole("manager", "CATALOG_MANAGER");
        var customer = register("customer");
        var suffix = UUID.randomUUID().toString().substring(0, 8);

        call(customer, HttpMethod.GET, "/api/admin/catalog/products", null).expectStatus().isForbidden();
        call(customer, HttpMethod.POST, "/api/admin/catalog/products", productBody("C-" + suffix, "Nope", "nope-" + suffix)).expectStatus().isForbidden();
        web.get().uri("/api/admin/catalog/products").exchange().expectStatus().isUnauthorized();

        var created = json(call(manager, HttpMethod.POST, "/api/admin/catalog/products", productBody("BAT-" + suffix, "Willow Bat", "willow-bat-" + suffix)).expectStatus().isCreated());
        var id = (String) created.get("id");
        var edited = productBody("BAT-" + suffix, "Willow Bat Pro", "willow-bat-" + suffix);
        call(manager, HttpMethod.PUT, "/api/admin/catalog/products/" + id, edited).expectStatus().isOk();
        call(manager, HttpMethod.PUT, "/api/admin/catalog/products/" + id + "/attributes", Map.of("attributes", Map.of("material", "Willow"))).expectStatus().isOk();
        call(manager, HttpMethod.PATCH, "/api/admin/catalog/products/" + id + "/archive", null).expectStatus().isOk();
        // An archived product is final: a second archive is refused and writes no audit record.
        call(manager, HttpMethod.PATCH, "/api/admin/catalog/products/" + id + "/archive", null).expectStatus().is4xxClientError();

        var history = jsonList(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + id + "/history", null).expectStatus().isOk());
        assertThat(history.stream().map(h -> String.valueOf(h.get("action"))).toList()).containsExactly("ARCHIVED", "ATTRIBUTES_CHANGED", "UPDATED", "CREATED");
        assertThat(history).allSatisfy(h -> assertThat(h.get("actorId")).isEqualTo(manager.id().toString()));
        var updated = history.get(2);
        @SuppressWarnings("unchecked") var name = (Map<String, Object>) ((Map<String, Object>) updated.get("changes")).get("name");
        assertThat(name).containsEntry("before", "Willow Bat").containsEntry("after", "Willow Bat Pro");
        assertThat(((Map<?, ?>) updated.get("changes")).keySet().stream().map(String::valueOf).toList()).containsExactly("name");
    }

    @Test
    void aCatalogManagerCreatesADraftWithPriceAndStartingStockThatCustomersCannotSeeUntilPublished() {
        var manager = withRole("manager", "CATALOG_MANAGER");
        var customer = register("customer");
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var draft = new java.util.HashMap<String, Object>(Map.of("name", "Kashmir Willow Bat " + suffix, "description", "Light and balanced",
            "brandId", first("brands"), "categoryId", first("categories"), "sportId", first("sports"), "variantLabel", "Size 5",
            "mrp", 1500, "sellingPrice", 1299, "startingStock", 20));

        // Money rules: MRP never below the price; customers cannot use the wizard.
        var bad = new java.util.HashMap<>(draft);
        bad.put("mrp", 1000);
        call(manager, HttpMethod.POST, "/api/admin/catalog/products/draft", bad).expectStatus().isBadRequest();
        call(customer, HttpMethod.POST, "/api/admin/catalog/products/draft", draft).expectStatus().isForbidden();

        var created = json(call(manager, HttpMethod.POST, "/api/admin/catalog/products/draft", draft).expectStatus().isCreated());
        @SuppressWarnings("unchecked") var product = (Map<String, Object>) created.get("product");
        var id = (String) product.get("id");
        assertThat(product.get("status")).isEqualTo("DRAFT");
        assertThat((String) product.get("sku")).startsWith("KASHMIR-WILLOW-BAT").endsWith("SIZE-5");

        // Stock was set once, in the default warehouse.
        var stock = db.sql("SELECT available_quantity FROM inventory WHERE product_id = :id").bind("id", UUID.fromString(id)).map((r, m) -> r.get("available_quantity", Integer.class)).one().block();
        assertThat(stock).isEqualTo(20);

        // A draft is invisible to customers and anonymous visitors; staff see it.
        call(customer, HttpMethod.GET, "/api/catalog/products/" + id, null).expectStatus().isNotFound();
        web.get().uri("/api/catalog/products/" + id).exchange().expectStatus().isNotFound();
        assertThat(jsonList(web.get().uri("/api/catalog/products?size=500").exchange().expectStatus().isOk()).toString()).doesNotContain(id);
        call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + id, null).expectStatus().isOk();

        // The price can be changed (audited before and after); an MRP below the price is refused.
        call(manager, HttpMethod.PUT, "/api/admin/catalog/products/" + id + "/price", Map.of("mrp", 1400, "sellingPrice", 1499)).expectStatus().isBadRequest();
        call(manager, HttpMethod.PUT, "/api/admin/catalog/products/" + id + "/price", Map.of("mrp", 1600, "sellingPrice", 1399)).expectStatus().isOk();
        assertThat(json(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + id + "/price", null).expectStatus().isOk()).get("sellingPrice").toString()).startsWith("1399");

        // Publishing makes it visible.
        call(manager, HttpMethod.PATCH, "/api/admin/catalog/products/" + id + "/publish", null).expectStatus().isOk();
        web.get().uri("/api/catalog/products/" + id).exchange().expectStatus().isOk();

        var history = jsonList(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + id + "/history", null).expectStatus().isOk());
        assertThat(history.stream().map(h -> String.valueOf(h.get("action"))).toList())
            .containsExactly("PUBLISHED", "PRICE_CHANGED", "STARTING_STOCK_SET", "PRICE_CHANGED", "VARIANT_SET", "CREATED");
        @SuppressWarnings("unchecked") var priceChange = (Map<String, Map<String, Object>>) history.get(1).get("changes");
        assertThat(priceChange.get("sellingPrice")).containsEntry("before", "1299.00").containsEntry("after", "1399.00");
        assertThat(priceChange.get("mrp")).containsEntry("before", "1500.00").containsEntry("after", "1600.00");

        // There is no route for a catalog manager to change stock afterwards.
        call(manager, HttpMethod.PATCH, "/api/admin/inventory/stock-in", Map.of()).expectStatus().isForbidden();
    }

    @Test
    void sizesOfOneProductShareAFamilyAndTagsAreCleanedAndAudited() {
        var manager = withRole("manager", "CATALOG_MANAGER");
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var draft = Map.<String, Object>of("name", "Grip Gloves " + suffix, "brandId", first("brands"), "categoryId", first("categories"), "sportId", first("sports"),
            "variantLabel", "Small", "mrp", 500, "sellingPrice", 450, "startingStock", 5);
        @SuppressWarnings("unchecked") var first = (Map<String, Object>) json(call(manager, HttpMethod.POST, "/api/admin/catalog/products/draft", draft).expectStatus().isCreated()).get("product");
        var firstId = (String) first.get("id");

        var large = json(call(manager, HttpMethod.POST, "/api/admin/catalog/products/" + firstId + "/variants",
            Map.of("variantLabel", "Large", "mrp", 520, "sellingPrice", 470, "startingStock", 8)).expectStatus().isCreated());
        @SuppressWarnings("unchecked") var second = (Map<String, Object>) large.get("product");
        assertThat(second.get("name")).isEqualTo(first.get("name"));
        assertThat(second.get("sku")).isNotEqualTo(first.get("sku"));
        assertThat(second.get("status")).isEqualTo("DRAFT");

        var family = jsonList(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + firstId + "/variants", null).expectStatus().isOk());
        assertThat(family.stream().map(v -> String.valueOf(v.get("label"))).toList()).containsExactly("Small", "Large");
        // a label is required for a variant
        call(manager, HttpMethod.POST, "/api/admin/catalog/products/" + firstId + "/variants",
            Map.of("variantLabel", " ", "mrp", 520, "sellingPrice", 470, "startingStock", 8)).expectStatus().isBadRequest();

        // A copy is a new draft with a new SKU, the same price, no stock, and is not a variant of the original.
        @SuppressWarnings("unchecked") var copy = (Map<String, Object>) json(call(manager, HttpMethod.POST, "/api/admin/catalog/products/" + firstId + "/duplicate", null).expectStatus().isCreated()).get("product");
        assertThat(copy.get("status")).isEqualTo("DRAFT");
        assertThat(copy.get("sku")).isNotIn(first.get("sku"), second.get("sku"));
        assertThat(String.valueOf(copy.get("name"))).endsWith("(copy)");
        assertThat(copy.get("images").toString()).isEqualTo("[]");
        var copyStock = db.sql("SELECT available_quantity FROM inventory WHERE product_id = :id").bind("id", UUID.fromString((String) copy.get("id"))).map((r, m) -> r.get("available_quantity", Integer.class)).one().block();
        assertThat(copyStock).isZero();
        assertThat(jsonList(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + firstId + "/variants", null).expectStatus().isOk())).hasSize(2);

        call(manager, HttpMethod.PUT, "/api/admin/catalog/products/" + firstId + "/tags", Map.of("tags", List.of(" Left Hand ", "left hand", "Gloves"))).expectStatus().isOk();
        @SuppressWarnings("unchecked") var tags = (List<String>) json(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + firstId + "/tags", null).expectStatus().isOk()).get("tags");
        assertThat(tags).containsExactly("gloves", "left hand");
        call(manager, HttpMethod.PUT, "/api/admin/catalog/products/" + firstId + "/tags", Map.of("tags", List.of("<script>"))).expectStatus().is4xxClientError();
        var history = jsonList(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + firstId + "/history", null).expectStatus().isOk());
        assertThat(history.stream().map(h -> String.valueOf(h.get("action"))).toList()).contains("TAGS_CHANGED", "VARIANT_SET");
    }

    @Test
    void aCatalogManagerCannotReachAnythingBeyondProducts() {
        var manager = withRole("manager", "CATALOG_MANAGER");
        var someone = UUID.randomUUID();
        var forbidden = List.of(
            // sports, categories, brands: read for the dropdowns only; changes stay with administrators
            Map.entry(HttpMethod.POST, "/api/admin/catalog/sports"),
            Map.entry(HttpMethod.POST, "/api/admin/catalog/categories"),
            Map.entry(HttpMethod.POST, "/api/admin/catalog/brands"),
            Map.entry(HttpMethod.POST, "/api/admin/catalog/sports/" + someone + "/archive"),
            // payments, refunds, orders
            Map.entry(HttpMethod.GET, "/api/v1/admin/refunds"),
            Map.entry(HttpMethod.POST, "/api/v1/admin/payments/" + someone + "/refunds"),
            Map.entry(HttpMethod.GET, "/api/v1/admin/orders"),
            // stock and prices outside the product wizard
            Map.entry(HttpMethod.PATCH, "/api/admin/inventory/adjust"),
            Map.entry(HttpMethod.PATCH, "/api/admin/inventory/stock-in"),
            Map.entry(HttpMethod.POST, "/api/admin/prices"),
            // roles, administration
            Map.entry(HttpMethod.GET, "/api/v1/admin/catalog-managers"),
            Map.entry(HttpMethod.POST, "/api/v1/admin/catalog-managers"),
            Map.entry(HttpMethod.POST, "/api/v1/admin/ground-owners"),
            Map.entry(HttpMethod.GET, "/api/v1/admin/outbox"),
            Map.entry(HttpMethod.GET, "/api/v1/admin/fulfilment"));
        for (var route : forbidden) {
            var body = route.getKey() == HttpMethod.GET ? null : Map.of();
            call(manager, route.getKey(), route.getValue(), body).expectStatus().isForbidden();
        }
        // The read-only dropdown lists are open to them.
        call(manager, HttpMethod.GET, "/api/admin/catalog/sports", null).expectStatus().isOk();
        call(manager, HttpMethod.GET, "/api/admin/catalog/brands", null).expectStatus().isOk();
        call(manager, HttpMethod.GET, "/api/admin/catalog/categories", null).expectStatus().isOk();
    }

    private String draft(Account manager, String name, String label, int stock) {
        var body = new java.util.HashMap<String, Object>(Map.of("name", name, "brandId", first("brands"), "categoryId", first("categories"), "sportId", first("sports"),
            "mrp", 1500, "sellingPrice", 1299, "startingStock", stock));
        if (label != null) {
            body.put("variantLabel", label);
        }
        @SuppressWarnings("unchecked") var product = (Map<String, Object>) json(call(manager, HttpMethod.POST, "/api/admin/catalog/products/draft", body).expectStatus().isCreated()).get("product");
        return (String) product.get("id");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> overview(Account who, String... queryPairs) {
        return ((List<Map<String, Object>>) json(overviewCall(who, queryPairs).expectStatus().isOk()).get("items"));
    }

    /** {@code queryPairs} are name, value, name, value ...; values are encoded properly (a raw string would be treated as a URI template). */
    private WebTestClient.ResponseSpec overviewCall(Account who, String... queryPairs) {
        return web.get().uri(b -> {
            b.path("/api/admin/catalog/products/overview");
            for (int i = 0; i < queryPairs.length; i += 2) {
                b.queryParam(queryPairs[i], "{v" + i + "}");
            }
            var vars = new java.util.HashMap<String, Object>();
            for (int i = 0; i < queryPairs.length; i += 2) {
                vars.put("v" + i, queryPairs[i + 1]);
            }
            return b.build(vars);
        }).headers(h -> h.setBearerAuth(who.token())).exchange();
    }

    @Test
    void staffSeeEveryProductWithItsStatusPriceStockAndLowStockAndCanSearchAndFilter() {
        var manager = withRole("manager", "CATALOG_MANAGER");
        var customer = register("customer");
        var tag = UUID.randomUUID().toString().substring(0, 8);
        var low = draft(manager, "Overview Low " + tag, null, 2);      // 2 left, reorder level 5: low stock
        var fine = draft(manager, "Overview Fine " + tag, null, 50);
        call(manager, HttpMethod.PATCH, "/api/admin/catalog/products/" + fine + "/publish", null).expectStatus().isOk();

        call(customer, HttpMethod.GET, "/api/admin/catalog/products/overview", null).expectStatus().isForbidden();
        web.get().uri("/api/admin/catalog/products/overview").exchange().expectStatus().isUnauthorized();

        var found = overview(manager, "search", tag);
        assertThat(found).extracting(r -> r.get("id")).containsExactlyInAnyOrder(low, fine);
        var lowRow = found.stream().filter(r -> low.equals(r.get("id"))).findFirst().orElseThrow();
        assertThat(lowRow).containsEntry("status", "DRAFT").containsEntry("lowStock", true).containsEntry("availableQuantity", 2);
        assertThat(lowRow.get("sellingPrice").toString()).startsWith("1299");
        var fineRow = found.stream().filter(r -> fine.equals(r.get("id"))).findFirst().orElseThrow();
        assertThat(fineRow).containsEntry("status", "PUBLISHED").containsEntry("lowStock", false);

        assertThat(overview(manager, "search", tag, "status", "DRAFT")).extracting(r -> r.get("id")).containsExactly(low);
        assertThat(overview(manager, "search", tag, "status", "PUBLISHED")).extracting(r -> r.get("id")).containsExactly(fine);
        assertThat(overview(manager, "search", tag, "lowStock", "true")).extracting(r -> r.get("id")).containsExactly(low);
        assertThat(overview(manager, "search", (String) lowRow.get("sku"))).extracting(r -> r.get("id")).contains(low);
        // A search is text, not a pattern: wildcard characters match nothing special.
        assertThat(overview(manager, "search", "%%%_" + tag)).isEmpty();
        call(manager, HttpMethod.PATCH, "/api/admin/catalog/products/" + fine + "/archive", null).expectStatus().isOk();
        assertThat(overview(manager, "search", tag, "status", "ARCHIVED")).extracting(r -> r.get("id")).containsExactly(fine);

        overviewCall(manager, "status", "bogus").expectStatus().isBadRequest();
        overviewCall(manager, "size", "400").expectStatus().isBadRequest();
        overviewCall(manager, "page", "-1").expectStatus().isBadRequest();
    }

    @Test
    void thePublicProductPageOnlyEverSeesPublishedSizesOfTheFamily() {
        var manager = withRole("manager", "CATALOG_MANAGER");
        var tag = UUID.randomUUID().toString().substring(0, 8);
        var five = draft(manager, "Sizeable Bat " + tag, "Size 5", 3);
        @SuppressWarnings("unchecked") var six = (String) ((Map<String, Object>) json(call(manager, HttpMethod.POST, "/api/admin/catalog/products/" + five + "/variants",
            Map.of("variantLabel", "Size 6", "mrp", 1600, "sellingPrice", 1399, "startingStock", 3)).expectStatus().isCreated()).get("product")).get("id");

        assertThat(jsonList(web.get().uri("/api/catalog/products/" + five + "/variants").exchange().expectStatus().isOk())).isEmpty(); // nothing published yet
        call(manager, HttpMethod.PATCH, "/api/admin/catalog/products/" + five + "/publish", null).expectStatus().isOk();
        var onlyFive = jsonList(web.get().uri("/api/catalog/products/" + five + "/variants").exchange().expectStatus().isOk());
        assertThat(onlyFive).extracting(v -> v.get("label")).containsExactly("Size 5");             // the draft sibling is not shown
        assertThat(jsonList(web.get().uri("/api/catalog/products/" + six + "/variants").exchange().expectStatus().isOk())).isEmpty(); // a draft page lists nothing
        call(manager, HttpMethod.PATCH, "/api/admin/catalog/products/" + six + "/publish", null).expectStatus().isOk();
        var both = jsonList(web.get().uri("/api/catalog/products/" + six + "/variants").exchange().expectStatus().isOk());
        assertThat(both).extracting(v -> v.get("label")).containsExactly("Size 5", "Size 6");
        assertThat(both).extracting(v -> v.get("productId")).containsExactly(five, six);
    }
}
