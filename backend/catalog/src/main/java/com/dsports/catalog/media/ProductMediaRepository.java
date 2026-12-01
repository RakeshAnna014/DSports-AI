package com.dsports.catalog.media;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface ProductMediaRepository {

    Mono<Void> insert(ProductMedia media);

    Mono<Void> update(ProductMedia media);

    Mono<Void> delete(UUID id);

    Mono<ProductMedia> find(UUID id);

    /** Photos shared with the whole family of this product (including its own shared ones), in display order. */
    Flux<ProductMedia> familyPhotos(UUID productId);

    /** Photos only this product has (its override). */
    Flux<ProductMedia> variantPhotos(UUID productId);

    /** This product and every other product of its family. */
    Flux<UUID> familyMembers(UUID productId);

    /**
     * Makes the shop's picture list for {@code productId} match {@code photos}: when there are photos they replace whatever pictures
     * the product had (the first main one becomes the primary picture); when there are none only previously uploaded photos are removed
     * and pictures that were entered as plain addresses before this feature stay.
     */
    Mono<Void> project(UUID productId, List<ProductMedia> photos);

    /** Which of these ids are registered. */
    Mono<Set<UUID>> existing(Collection<UUID> ids);
}
