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

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Product photos over real HTTP on the whole application with a throwaway PostgreSQL and a real (temporary) storage folder:
 * safe upload, three sizes, family sharing with per-variant override, main photo and order, audit, read-only serving,
 * and every refusal (SVG, disguised, too large, huge dimensions, too many, too many uploads, wrong role).
 */
@Tag("integration")
@SpringBootTest(classes = DSportsApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "app.ground.expiry-initial-delay=PT24H", "app.orders.expiry-initial-delay=PT24H", "app.outbox.initial-delay=PT24H",
    "app.media.cleanup-initial-delay=PT24H"})
class ProductMediaHttpIntegrationTest {

    private static final String PASSWORD = "Sup3rSecret!pass";
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    private static final Path MEDIA_DIR;

    static {
        POSTGRES.start();
        try {
            MEDIA_DIR = Files.createTempDirectory("dsports-media-test");
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.r2dbc.url", () -> "r2dbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getFirstMappedPort() + "/" + POSTGRES.getDatabaseName());
        registry.add("spring.r2dbc.username", POSTGRES::getUsername);
        registry.add("spring.r2dbc.password", POSTGRES::getPassword);
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("app.media.local-dir", MEDIA_DIR::toString);
    }

    @Autowired private WebTestClient web;
    @Autowired private DatabaseClient db;
    @org.springframework.boot.test.web.server.LocalServerPort private int port;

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
        var account = register("media-manager");
        db.sql("INSERT INTO customer_roles (customer_id, role) VALUES (:id, 'CATALOG_MANAGER')").bind("id", account.id()).fetch().rowsUpdated().block();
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

    private String newProduct(Account manager, String label) {
        var suffix = UUID.randomUUID().toString().substring(0, 8);
        var draft = new HashMap<String, Object>(Map.of("name", "Photo Bat " + suffix, "brandId", first("brands"), "categoryId", first("categories"),
            "sportId", first("sports"), "mrp", 1500, "sellingPrice", 1299, "startingStock", 5));
        if (label != null) {
            draft.put("variantLabel", label);
        }
        @SuppressWarnings("unchecked") var product = (Map<String, Object>) json(call(manager, HttpMethod.POST, "/api/admin/catalog/products/draft", draft).expectStatus().isCreated()).get("product");
        return (String) product.get("id");
    }

    private static byte[] image(int w, int h, Color color, String format) throws Exception {
        var img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, w, h);
        g.setColor(Color.WHITE);
        g.fillOval(w / 4, h / 4, w / 2, h / 2);
        g.dispose();
        var out = new ByteArrayOutputStream();
        ImageIO.write(img, format, out);
        return out.toByteArray();
    }

    private WebTestClient.ResponseSpec upload(Account who, String productId, byte[] bytes, String filename, String contentType, String alt, String scope) {
        var parts = new MultipartBodyBuilder();
        parts.part("file", new ByteArrayResource(bytes)).filename(filename).contentType(MediaType.parseMediaType(contentType));
        if (alt != null) {
            parts.part("alt", alt);
        }
        return web.post().uri("/api/admin/catalog/products/" + productId + "/media" + (scope == null ? "" : "?scope=" + scope))
            .headers(h -> h.setBearerAuth(who.token())).body(BodyInserters.fromMultipartData(parts.build())).exchange();
    }

    private Map<String, Object> uploadOk(Account who, String productId, Color color) throws Exception {
        return json(upload(who, productId, image(900, 600, color, "jpg"), "bat.jpg", "image/jpeg", null, null).expectStatus().isCreated());
    }

    @SuppressWarnings("unchecked")
    private String publicImageUrl(String productId) {
        var images = (List<Map<String, Object>>) json(web.get().uri("/api/catalog/products/" + productId).exchange().expectStatus().isOk()).get("images");
        return images.isEmpty() ? null : (String) images.get(0).get("url");
    }

    private long storedFiles() throws Exception {
        try (Stream<Path> files = Files.walk(MEDIA_DIR)) {
            return files.filter(Files::isRegularFile).count();
        }
    }

    @Test
    void uploadStoresThreeSizesServesThemReadOnlyAndFeedsTheShopPictureList() throws Exception {
        var manager = manager();
        var productId = newProduct(manager, null);
        var before = storedFiles();

        var photo = json(upload(manager, productId, image(2400, 1600, Color.RED, "jpg"), "front.jpg", "image/jpeg", "Front of the bat", null).expectStatus().isCreated());
        var id = (String) photo.get("id");
        assertThat(photo).containsEntry("main", true).containsEntry("altText", "Front of the bat").containsEntry("scope", "FAMILY");
        assertThat(storedFiles() - before).isEqualTo(3);

        // The three sizes are served publicly, read-only, with the right headers and a long cache.
        var sizes = new HashMap<String, Integer>();
        for (var size : List.of("thumb", "card", "full")) {
            var result = web.get().uri("/api/media/" + id + "/" + size).exchange().expectStatus().isOk()
                .expectHeader().contentType(MediaType.IMAGE_JPEG)
                .expectHeader().valueEquals("X-Content-Type-Options", "nosniff")
                .expectHeader().value("Cache-Control", v -> assertThat(v).contains("max-age=31536000").contains("immutable").contains("public"))
                .expectBody(byte[].class).returnResult();
            sizes.put(size, ImageIO.read(new java.io.ByteArrayInputStream(result.getResponseBody())).getWidth());
        }
        assertThat(sizes).containsEntry("thumb", 200).containsEntry("card", 600).containsEntry("full", 1600);
        web.get().uri("/api/media/" + id).exchange().expectStatus().isOk(); // bare id = full size

        // Read-only: nothing but GET.
        web.post().uri("/api/media/" + id + "/full").exchange().expectStatus().isUnauthorized();
        web.delete().uri("/api/media/" + id + "/full").exchange().expectStatus().isUnauthorized();
        web.put().uri("/api/media/" + id + "/full").exchange().expectStatus().isUnauthorized();

        // The shop's picture list for the product now points at it, as the primary picture.
        @SuppressWarnings("unchecked") var images = (List<Map<String, Object>>) json(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + productId, null).expectStatus().isOk()).get("images");
        assertThat(images).hasSize(1);
        assertThat(images.get(0)).containsEntry("url", "/api/media/" + id + "/full").containsEntry("primary", true);

        // Publishing and editing a product that has photos keeps them, and the public product shows the photo.
        call(manager, HttpMethod.PATCH, "/api/admin/catalog/products/" + productId + "/publish", null).expectStatus().isOk();
        assertThat(publicImageUrl(productId)).isEqualTo("/api/media/" + id + "/full");
        assertThat(jsonList(web.get().uri("/api/catalog/products?size=500").exchange().expectStatus().isOk()).stream()
            .filter(p -> productId.equals(p.get("id"))).map(p -> p.get("imageUrl")).toList()).containsExactly("/api/media/" + id + "/full");
        var current = json(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + productId, null).expectStatus().isOk());
        var edit = new HashMap<String, Object>(Map.of("sku", current.get("sku"), "name", "Renamed photo bat", "slug", current.get("slug"),
            "brandId", current.get("brandId"), "categoryId", current.get("categoryId"), "sportId", current.get("sportId")));
        call(manager, HttpMethod.PUT, "/api/admin/catalog/products/" + productId, edit).expectStatus().isOk();
        assertThat(publicImageUrl(productId)).isEqualTo("/api/media/" + id + "/full");

        // Audited with who and what.
        var history = jsonList(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + productId + "/history", null).expectStatus().isOk());
        assertThat(history.stream().map(h -> String.valueOf(h.get("action"))).toList()).containsSubsequence("UPDATED", "PUBLISHED", "IMAGE_ADDED");
        assertThat(history).filteredOn(h -> "IMAGE_ADDED".equals(h.get("action"))).singleElement().satisfies(h -> assertThat(h.get("actorId")).isEqualTo(manager.id().toString()));
    }

    @Test
    void servingRefusesAnythingThatIsNotARegisteredPictureId() {
        for (var path : List.of("/api/media/..%2f..%2f..%2fetc%2fpasswd/full", "/api/media/%2e%2e%2f%2e%2e%2fapplication.yml", "/api/media/not-a-uuid/full",
            "/api/media/" + UUID.randomUUID() + "/full", "/api/media/" + UUID.randomUUID() + "/original", "/api/media/" + UUID.randomUUID() + "/..%2ffull",
            "/api/media/" + UUID.randomUUID() + "/full.svg")) {
            web.get().uri(java.net.URI.create("http://localhost:" + port + path)).exchange().expectStatus().value(s -> assertThat(s).as(path).isIn(400, 404));
        }
    }

    @Test
    void refusedFilesGetAFriendlyErrorAndNothingIsStored() throws Exception {
        var manager = manager();
        var productId = newProduct(manager, null);
        var before = storedFiles();
        var svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8);

        // SVG, even when it claims to be a JPEG; a page renamed to .png; a GIF; an empty file.
        for (var bad : List.of(svg, "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8), image(50, 50, Color.RED, "gif"), new byte[0])) {
            var body = json(upload(manager, productId, bad, "photo.jpg", "image/jpeg", null, null).expectStatus().isBadRequest());
            assertThat(String.valueOf(body)).doesNotContain("Exception").doesNotContain("at com.dsports");
        }
        // Too large in bytes (5 MB plus) and too large in pixels.
        var huge = new byte[5 * 1024 * 1024 + 1000];
        huge[0] = (byte) 0xFF;
        huge[1] = (byte) 0xD8;
        huge[2] = (byte) 0xFF;
        upload(manager, productId, huge, "huge.jpg", "image/jpeg", null, null).expectStatus().value(s -> assertThat(s).isIn(400, 413));
        upload(manager, productId, image(6001, 10, Color.RED, "png"), "wide.png", "image/png", null, null).expectStatus().isBadRequest();
        // Too long a description.
        upload(manager, productId, image(50, 50, Color.RED, "png"), "ok.png", "image/png", "x".repeat(201), null).expectStatus().isBadRequest();

        assertThat(storedFiles()).isEqualTo(before);
        @SuppressWarnings("unchecked") var images = (List<Object>) json(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + productId, null).expectStatus().isOk()).get("images");
        assertThat(images).isEmpty();
    }

    @Test
    void cameraAndLocationDataDoesNotSurviveAnUpload() throws Exception {
        var manager = manager();
        var productId = newProduct(manager, null);
        var plain = image(300, 200, Color.ORANGE, "jpg");
        var secret = "GPS-LAT-51.5074-OWNER-JANE";
        var tiff = new ByteArrayOutputStream();
        var t = new java.io.DataOutputStream(tiff);
        t.writeBytes("Exif\0\0MM");
        t.writeShort(42);
        t.writeInt(8);
        t.writeShort(1);       // one entry: the image description, standing in for owner/GPS text
        t.writeShort(0x010E);
        t.writeShort(2);
        t.writeInt(secret.length());
        t.writeInt(8 + 2 + 12 + 4);
        t.writeInt(0);
        t.writeBytes(secret);
        var segment = tiff.toByteArray();
        var withExif = new ByteArrayOutputStream();
        withExif.write(plain, 0, 2);
        withExif.write(0xFF);
        withExif.write(0xE1);
        withExif.write((segment.length + 2) >> 8);
        withExif.write((segment.length + 2) & 0xFF);
        withExif.write(segment);
        withExif.write(plain, 2, plain.length - 2);
        assertThat(new String(withExif.toByteArray(), StandardCharsets.ISO_8859_1)).contains(secret);

        var id = (String) json(upload(manager, productId, withExif.toByteArray(), "gps.jpg", "image/jpeg", null, null).expectStatus().isCreated()).get("id");
        for (var size : List.of("thumb", "card", "full")) {
            var bytes = web.get().uri("/api/media/" + id + "/" + size).exchange().expectStatus().isOk().expectBody(byte[].class).returnResult().getResponseBody();
            assertThat(new String(bytes, StandardCharsets.ISO_8859_1)).doesNotContain(secret).doesNotContain("Exif");
        }
    }

    @Test
    void photosBelongToTheFamilyAndAVariantCanHaveItsOwn() throws Exception {
        var manager = manager();
        var firstId = newProduct(manager, "Size 5");
        var large = json(call(manager, HttpMethod.POST, "/api/admin/catalog/products/" + firstId + "/variants",
            Map.of("variantLabel", "Size 6", "mrp", 1600, "sellingPrice", 1399, "startingStock", 3)).expectStatus().isCreated());
        @SuppressWarnings("unchecked") var secondId = (String) ((Map<String, Object>) large.get("product")).get("id");

        // A photo uploaded on one size is shown for the other.
        var shared = uploadOk(manager, firstId, Color.BLUE);
        @SuppressWarnings("unchecked") var secondImages = (List<Map<String, Object>>) json(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + secondId, null).expectStatus().isOk()).get("images");
        assertThat(secondImages).hasSize(1);
        assertThat(secondImages.get(0).get("url")).isEqualTo("/api/media/" + shared.get("id") + "/full");

        // The second size gets its own photo: it now shows only that; the first still shows the shared one.
        var own = json(upload(manager, secondId, image(600, 400, Color.GREEN, "jpg"), "six.jpg", "image/jpeg", "Size 6 only", "VARIANT").expectStatus().isCreated());
        assertThat(own).containsEntry("scope", "VARIANT").containsEntry("main", true);
        @SuppressWarnings("unchecked") var secondNow = (List<Map<String, Object>>) json(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + secondId, null).expectStatus().isOk()).get("images");
        assertThat(secondNow).extracting(m -> m.get("url")).containsExactly("/api/media/" + own.get("id") + "/full");
        @SuppressWarnings("unchecked") var firstNow = (List<Map<String, Object>>) json(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + firstId, null).expectStatus().isOk()).get("images");
        assertThat(firstNow).extracting(m -> m.get("url")).containsExactly("/api/media/" + shared.get("id") + "/full");

        // Removing the override brings the shared photos back.
        call(manager, HttpMethod.DELETE, "/api/admin/catalog/products/" + secondId + "/media/" + own.get("id"), null).expectStatus().isNoContent();
        @SuppressWarnings("unchecked") var secondBack = (List<Map<String, Object>>) json(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + secondId, null).expectStatus().isOk()).get("images");
        assertThat(secondBack).extracting(m -> m.get("url")).containsExactly("/api/media/" + shared.get("id") + "/full");
        web.get().uri("/api/media/" + own.get("id") + "/full").exchange().expectStatus().isNotFound(); // and its files are gone
    }

    @Test
    void mainPhotoOrderAndDescriptionCanBeChangedAndEveryChangeIsAudited() throws Exception {
        var manager = manager();
        var productId = newProduct(manager, null);
        var a = uploadOk(manager, productId, Color.RED);
        var b = uploadOk(manager, productId, Color.GREEN);
        var c = uploadOk(manager, productId, Color.BLUE);
        assertThat(List.of(a.get("main"), b.get("main"), c.get("main"))).containsExactly(true, false, false);
        var base = "/api/admin/catalog/products/" + productId + "/media";

        call(manager, HttpMethod.PATCH, base + "/" + c.get("id"), Map.of("main", true)).expectStatus().isOk();
        call(manager, HttpMethod.PATCH, base + "/" + b.get("id"), Map.of("altText", "  Side view  ")).expectStatus().isOk();
        call(manager, HttpMethod.PATCH, base + "/" + c.get("id"), Map.of("main", false)).expectStatus().isBadRequest(); // pick another main instead

        var order = List.of(b.get("id"), c.get("id"), a.get("id"));
        call(manager, HttpMethod.PUT, base + "/order", Map.of("ids", order)).expectStatus().isOk();
        call(manager, HttpMethod.PUT, base + "/order", Map.of("ids", List.of(a.get("id")))).expectStatus().isBadRequest(); // must list every photo

        @SuppressWarnings("unchecked") var listing = (Map<String, List<Map<String, Object>>>) (Map<?, ?>) json(call(manager, HttpMethod.GET, base, null).expectStatus().isOk());
        assertThat(listing.get("shared")).extracting(m -> m.get("id")).containsExactlyElementsOf(order);
        assertThat(listing.get("shared")).filteredOn(m -> Boolean.TRUE.equals(m.get("main"))).extracting(m -> m.get("id")).containsExactly(c.get("id"));
        assertThat(listing.get("shared").get(0).get("altText")).isEqualTo("Side view");

        // The shop list has the main photo first.
        @SuppressWarnings("unchecked") var images = (List<Map<String, Object>>) json(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + productId, null).expectStatus().isOk()).get("images");
        assertThat(images.get(0)).containsEntry("url", "/api/media/" + c.get("id") + "/full").containsEntry("primary", true);

        // Removing the main photo hands the role to another one.
        call(manager, HttpMethod.DELETE, base + "/" + c.get("id"), null).expectStatus().isNoContent();
        @SuppressWarnings("unchecked") var after = (Map<String, List<Map<String, Object>>>) (Map<?, ?>) json(call(manager, HttpMethod.GET, base, null).expectStatus().isOk());
        assertThat(after.get("shared")).hasSize(2).filteredOn(m -> Boolean.TRUE.equals(m.get("main"))).hasSize(1);
        call(manager, HttpMethod.DELETE, base + "/" + c.get("id"), null).expectStatus().isNotFound();

        var actions = jsonList(call(manager, HttpMethod.GET, "/api/admin/catalog/products/" + productId + "/history", null).expectStatus().isOk()).stream().map(h -> String.valueOf(h.get("action"))).toList();
        assertThat(actions).contains("IMAGE_ADDED", "PRIMARY_IMAGE_CHANGED", "IMAGE_UPDATED", "IMAGE_REMOVED");
        assertThat(actions.stream().filter("IMAGE_ADDED"::equals).count()).isEqualTo(3);
    }

    @Test
    void aProductHoldsAtMostEightPhotos() throws Exception {
        var manager = manager();
        var productId = newProduct(manager, null);
        for (int i = 0; i < 8; i++) {
            uploadOk(manager, productId, new Color(30 * i, 100, 200));
        }
        var before = storedFiles();
        var body = json(upload(manager, productId, image(100, 100, Color.RED, "jpg"), "ninth.jpg", "image/jpeg", null, null).expectStatus().isBadRequest());
        assertThat(String.valueOf(body)).contains("8");
        assertThat(storedFiles()).isEqualTo(before);
    }

    @Test
    void onlyStaffCanUploadAndEachUserIsLimitedToSixtyUploadsAnHour() throws Exception {
        var manager = manager();
        var productId = newProduct(manager, null);
        var customer = register("media-customer");
        var tiny = image(40, 40, Color.RED, "png");
        upload(customer, productId, tiny, "a.png", "image/png", null, null).expectStatus().isForbidden();
        web.post().uri("/api/admin/catalog/products/" + productId + "/media").exchange().expectStatus().isUnauthorized();
        call(customer, HttpMethod.GET, "/api/admin/catalog/products/" + productId + "/media", null).expectStatus().isForbidden();

        // 60 attempts are allowed (most are refused because the product is full, but each one counts); the 61st is turned away.
        for (int i = 0; i < 60; i++) {
            upload(manager, productId, tiny, "a.png", "image/png", null, null).expectStatus().value(s -> assertThat(s).isIn(201, 400));
        }
        upload(manager, productId, tiny, "a.png", "image/png", null, null).expectStatus().isEqualTo(429);
        // Another user is not affected.
        var other = manager();
        upload(other, productId, tiny, "a.png", "image/png", null, null).expectStatus().value(s -> assertThat(s).isIn(201, 400));
    }
}
