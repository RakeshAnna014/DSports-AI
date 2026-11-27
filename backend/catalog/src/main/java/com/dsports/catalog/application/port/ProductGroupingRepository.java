package com.dsports.catalog.application.port;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Which family a product belongs to, its variant label, and its search tags. */
public interface ProductGroupingRepository {

    record Variant(UUID productId, UUID familyId, String label) { }

    Mono<Void> saveVariant(Variant variant);

    Mono<Variant> findVariant(UUID productId);

    /** Siblings in the same family (including the product itself), oldest first. */
    Flux<Variant> familyOf(UUID productId);

    Mono<List<String>> tags(UUID productId);

    Mono<Void> replaceTags(UUID productId, List<String> tags);
}
