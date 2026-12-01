package com.dsports.catalog.media;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MediaStorageTest {

    private static final byte[] CONTENT = {1, 2, 3, 4, 5};

    private static String key() {
        return UUID.randomUUID() + "/card.jpg";
    }

    @Test
    void keysMustBeTheExactShapeTheApplicationWrites() {
        assertThat(MediaStorage.isValidKey(key())).isTrue();
        for (var bad : List.of("../x.jpg", "../../etc/passwd", "a/b/c.jpg", "/etc/passwd", UUID.randomUUID() + "/../full.jpg",
            UUID.randomUUID() + "/full.svg", UUID.randomUUID() + "/original.jpg", UUID.randomUUID().toString().toUpperCase() + "/full.jpg",
            UUID.randomUUID() + "/full.jpg\n", "%2e%2e/full.jpg", "")) {
            assertThat(MediaStorage.isValidKey(bad)).as(bad).isFalse();
        }
        assertThat(MediaStorage.isValidKey(null)).isFalse();
    }

    @Test
    void localDiskStoresReadsListsAndDeletes(@TempDir Path dir) throws Exception {
        var storage = new LocalDiskMediaStorage(dir);
        var key = key();

        storage.put(key, CONTENT, "image/jpeg").block();
        assertThat(storage.get(key).block()).isEqualTo(CONTENT);
        assertThat(storage.list().collectList().block()).extracting(MediaStorage.Entry::key).containsExactly(key);

        storage.delete(key).block();
        assertThat(storage.get(key).block()).isNull();
        storage.delete(key).block(); // deleting twice is fine
        assertThat(storage.list().collectList().block()).isEmpty();
        assertThat(Files.list(dir)).isEmpty(); // the empty folder is removed too
    }

    @Test
    void localDiskRefusesPathTraversal(@TempDir Path dir) throws Exception {
        var storage = new LocalDiskMediaStorage(dir.resolve("media"));
        Files.createDirectories(dir.resolve("media"));
        Files.writeString(dir.resolve("secret.txt"), "secret");

        for (var evil : List.of("../secret.txt", "../../secret.txt", "..\\secret.txt", UUID.randomUUID() + "/../../secret.txt", "/etc/passwd")) {
            assertThatThrownBy(() -> storage.get(evil).block()).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> storage.put(evil, CONTENT, "image/jpeg").block()).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> storage.delete(evil).block()).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(Files.readString(dir.resolve("secret.txt"))).isEqualTo("secret");
    }

    // ---- the cloud adapter, against a fake of the storage JSON API (no real bucket is ever contacted) ----

    private HttpServer server;
    private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
    private final List<String> seenAuthorization = new java.util.concurrent.CopyOnWriteArrayList<>();
    private GcsMediaStorage gcs;

    @BeforeEach
    void startFakeBucket() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
        gcs = new GcsMediaStorage(WebClient.builder(), "http://127.0.0.1:" + server.getAddress().getPort(), "test-bucket", () -> Mono.just("fake-token"));
    }

    @AfterEach
    void stopFakeBucket() {
        server.stop(0);
    }

    private void handle(HttpExchange ex) throws IOException {
        seenAuthorization.add(String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
        var rawPath = ex.getRequestURI().getRawPath();
        var query = ex.getRequestURI().getRawQuery() == null ? "" : ex.getRequestURI().getRawQuery();
        var method = ex.getRequestMethod();
        int status = 404;
        byte[] body = new byte[0];
        if (rawPath.startsWith("/upload/storage/v1/b/test-bucket/o") && method.equals("POST")) {
            var name = URLDecoder.decode(param(query, "name"), StandardCharsets.UTF_8);
            objects.put(name, ex.getRequestBody().readAllBytes());
            status = 200;
            body = "{}".getBytes(StandardCharsets.UTF_8);
        } else if (rawPath.equals("/storage/v1/b/test-bucket/o") && method.equals("GET")) {
            var all = new TreeMap<>(objects);
            var start = query.contains("pageToken=") ? Integer.parseInt(param(query, "pageToken")) : 0;
            var names = List.copyOf(all.keySet());
            var end = Math.min(names.size(), start + 2); // two per page, to exercise paging
            var json = new StringBuilder("{\"items\":[");
            for (int i = start; i < end; i++) {
                json.append(i > start ? "," : "").append("{\"name\":\"").append(names.get(i)).append("\",\"updated\":\"").append(Instant.parse("2026-01-01T00:00:00Z")).append("\"}");
            }
            json.append("]");
            if (end < names.size()) {
                json.append(",\"nextPageToken\":\"").append(end).append("\"");
            }
            json.append("}");
            status = 200;
            ex.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
            body = json.toString().getBytes(StandardCharsets.UTF_8);
        } else if (rawPath.startsWith("/storage/v1/b/test-bucket/o/")) {
            var name = URLDecoder.decode(rawPath.substring("/storage/v1/b/test-bucket/o/".length()), StandardCharsets.UTF_8);
            if (method.equals("GET") && objects.containsKey(name)) {
                status = 200;
                body = objects.get(name);
            } else if (method.equals("DELETE")) {
                status = objects.remove(name) != null ? 204 : 404;
            }
        }
        ex.sendResponseHeaders(status, status == 204 ? -1 : body.length == 0 && status == 404 ? -1 : body.length);
        if (status != 204 && !(body.length == 0 && status == 404)) {
            ex.getResponseBody().write(body);
        }
        ex.close();
    }

    private static String param(String query, String name) {
        for (var part : query.split("&")) {
            if (part.startsWith(name + "=")) {
                return part.substring(name.length() + 1);
            }
        }
        return "";
    }

    @Test
    void gcsStoresReadsDeletesAndListsAcrossPagesUsingTheBearerToken() {
        var keys = List.of(key(), key(), key(), key(), key());
        keys.forEach(k -> gcs.put(k, CONTENT, "image/jpeg").block(Duration.ofSeconds(10)));
        assertThat(objects).containsOnlyKeys(keys);

        assertThat(gcs.get(keys.get(0)).block(Duration.ofSeconds(10))).isEqualTo(CONTENT);
        assertThat(gcs.list().map(MediaStorage.Entry::key).collectList().block(Duration.ofSeconds(10))).containsExactlyInAnyOrderElementsOf(keys);

        gcs.delete(keys.get(0)).block(Duration.ofSeconds(10));
        assertThat(objects).doesNotContainKey(keys.get(0));
        assertThat(gcs.get(keys.get(0)).block(Duration.ofSeconds(10))).isNull(); // gone: empty, not an error
        gcs.delete(keys.get(0)).block(Duration.ofSeconds(10)); // deleting a missing object is fine

        assertThat(seenAuthorization).isNotEmpty().allMatch("Bearer fake-token"::equals);
    }

    @Test
    void gcsNeverSendsAnInvalidKeyToTheBucket() {
        assertThatThrownBy(() -> gcs.put("../x", CONTENT, "image/jpeg")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> gcs.get("../x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> gcs.delete("a/b/c")).isInstanceOf(IllegalArgumentException.class);
        assertThat(seenAuthorization).isEmpty();
    }
}
