package com.dsports.catalog.media;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;

/**
 * Where processed pictures are kept. The application only ever speaks to this port, so the local folder used in development and the
 * cloud bucket used in production are interchangeable. Keys are always {@code <random-uuid>/<size>.<ext>}; anything else is refused.
 */
public interface MediaStorage {

    record Entry(String key, Instant lastModified) {
    }

    Mono<Void> put(String key, byte[] content, String contentType);

    /** The stored bytes, or empty when the key does not exist. */
    Mono<byte[]> get(String key);

    /** Deleting a key that does not exist is not an error. */
    Mono<Void> delete(String key);

    /** Every stored key (used only by the orphan cleanup job). */
    Flux<Entry> list();

    /** True for a key of the exact shape this application writes. Used by every adapter before touching storage. */
    static boolean isValidKey(String key) {
        return key != null && key.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/(thumb|card|full)\\.(jpg|png)");
    }

    static String requireValid(String key) {
        if (!isValidKey(key)) {
            throw new IllegalArgumentException("Invalid media key");
        }
        return key;
    }
}
