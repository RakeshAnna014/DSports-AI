package com.dsports.catalog.media;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Production storage: a Google Cloud Storage bucket, spoken to over its documented JSON API with the non-blocking web client
 * (no extra library). The access token comes from the injected supplier (on Cloud Run: the service account's metadata token),
 * and the API base address is configurable so the adapter is tested against a local fake server and never against a real bucket.
 */
public class GcsMediaStorage implements MediaStorage {

    private static final ParameterizedTypeReference<Map<String, Object>> JSON = new ParameterizedTypeReference<>() { };

    private final WebClient client;
    private final String bucket;
    private final Supplier<Mono<String>> accessToken;

    public GcsMediaStorage(WebClient.Builder builder, String apiBase, String bucket, Supplier<Mono<String>> accessToken) {
        this.client = builder.baseUrl(apiBase).build();
        this.bucket = bucket;
        this.accessToken = accessToken;
    }

    /** The token source for Cloud Run and other Google environments: the metadata server of the running service account. */
    public static Supplier<Mono<String>> metadataServerToken(WebClient.Builder builder) {
        var metadata = builder.baseUrl("http://metadata.google.internal").build();
        return () -> metadata.get().uri("/computeMetadata/v1/instance/service-accounts/default/token")
            .header("Metadata-Flavor", "Google").retrieve().bodyToMono(JSON).map(m -> String.valueOf(m.get("access_token")));
    }

    @Override
    public Mono<Void> put(String key, byte[] content, String contentType) {
        MediaStorage.requireValid(key);
        return accessToken.get().flatMap(token -> client.post()
            .uri(u -> u.path("/upload/storage/v1/b/{bucket}/o").queryParam("uploadType", "media").queryParam("name", "{name}").build(bucket, key))
            .headers(h -> h.setBearerAuth(token))
            .contentType(MediaType.parseMediaType(contentType)).bodyValue(content)
            .retrieve().toBodilessEntity()).then();
    }

    @Override
    public Mono<byte[]> get(String key) {
        MediaStorage.requireValid(key);
        return accessToken.get().flatMap(token -> client.get()
            .uri(u -> u.path("/storage/v1/b/{bucket}/o/{name}").queryParam("alt", "media").build(bucket, key))
            .headers(h -> h.setBearerAuth(token))
            .retrieve().bodyToMono(byte[].class)
            .onErrorResume(WebClientResponseException.NotFound.class, e -> Mono.empty()));
    }

    @Override
    public Mono<Void> delete(String key) {
        MediaStorage.requireValid(key);
        return accessToken.get().flatMap(token -> client.delete()
            .uri(u -> u.path("/storage/v1/b/{bucket}/o/{name}").build(bucket, key))
            .headers(h -> h.setBearerAuth(token))
            .retrieve().toBodilessEntity()
            .onErrorResume(WebClientResponseException.NotFound.class, e -> Mono.empty())).then();
    }

    @Override
    public Flux<Entry> list() {
        return accessToken.get().flatMapMany(token -> page(token, null));
    }

    @SuppressWarnings("unchecked")
    private Flux<Entry> page(String token, String pageToken) {
        return client.get().uri(u -> {
                var b = u.path("/storage/v1/b/{bucket}/o");
                if (pageToken != null) {
                    b.queryParam("pageToken", "{pageToken}");
                    return b.build(bucket, pageToken);
                }
                return b.build(bucket);
            }).headers(h -> h.setBearerAuth(token)).retrieve()
            .bodyToMono(JSON).flatMapMany(body -> {
                var items = (List<Map<String, Object>>) body.getOrDefault("items", List.of());
                var entries = Flux.fromIterable(items)
                    .map(i -> new Entry(String.valueOf(i.get("name")), Instant.parse(String.valueOf(i.get("updated")))))
                    .filter(e -> MediaStorage.isValidKey(e.key()));
                var next = (String) body.get("nextPageToken");
                return next == null ? entries : entries.concatWith(Flux.defer(() -> page(token, next)));
            });
    }
}
