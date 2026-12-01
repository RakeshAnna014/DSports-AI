package com.dsports.catalog.media;

import com.dsports.catalog.application.result.ProductAuditEntry.Action;
import com.dsports.catalog.application.result.ProductAuditEntry.Change;
import com.dsports.catalog.application.usecase.AuditedProductAdmin;
import com.dsports.catalog.media.ProductMedia.Scope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Staff photo management for a product, with every change audited in the same transaction as the change itself.
 * <ul>
 *   <li>Photos belong to the product's FAMILY and show for every size/weight/colour; a variant can instead have its own photos.</li>
 *   <li>At most {@value #MAX_PER_SET} photos in a set; exactly one is the main photo.</li>
 *   <li>After each change the shop's picture list for every affected product is rebuilt, so the shop and the AI read the same pictures.</li>
 * </ul>
 */
public class ProductMediaService {

    public static final int MAX_PER_SET = 8;
    private static final Logger log = LoggerFactory.getLogger(ProductMediaService.class);
    private static final int MAX_ALT_LENGTH = 200;

    private final ProductMediaRepository media;
    private final MediaStorage storage;
    private final AuditedProductAdmin products;
    private final TransactionalOperator tx;
    private final Clock clock;
    /** Decoding a large picture needs a lot of memory; only a couple run at once. */
    private final Semaphore processing = new Semaphore(2);

    public ProductMediaService(ProductMediaRepository media, MediaStorage storage, AuditedProductAdmin products, TransactionalOperator tx, Clock clock) {
        this.media = media;
        this.storage = storage;
        this.products = products;
        this.tx = tx;
        this.clock = clock;
    }

    /** Everything staff see for one product: the family's shared photos and this product's own override photos. */
    public record Photos(List<ProductMedia> shared, List<ProductMedia> own) {
    }

    public Mono<Photos> photos(UUID productId) {
        return products.find(productId).then(Mono.zip(media.familyPhotos(productId).collectList(), media.variantPhotos(productId).collectList(), Photos::new));
    }

    public Mono<ProductMedia> upload(UUID actor, UUID productId, Scope scope, byte[] original, String altText) {
        return products.find(productId).then(Mono.defer(() -> {
            var alt = cleanAlt(altText);
            return set(productId, scope).collectList().flatMap(existing -> {
                if (existing.size() >= MAX_PER_SET) {
                    return Mono.error(new MediaRejectedException("A product can have at most " + MAX_PER_SET + " photos. Remove one before adding another."));
                }
                return process(original).flatMap(processed -> {
                    var id = UUID.randomUUID();
                    var order = existing.stream().mapToInt(ProductMedia::displayOrder).max().orElse(-1) + 1;
                    var row = new ProductMedia(id, productId, scope, processed.contentType(), processed.width(), processed.height(),
                        processed.sizes().get(ImageProcessor.Size.FULL).length, alt, order, existing.isEmpty(), actor, clock.instant());
                    return storeAll(row, processed)
                        .then(tx.transactional(media.insert(row)
                            .then(rebuild(productId, scope))
                            .then(products.record(actor, productId, Action.IMAGE_ADDED, Map.of("photo", new Change(null, describe(row)))))))
                        .onErrorResume(e -> deleteAll(row).then(Mono.error(e)))
                        .thenReturn(row);
                });
            });
        }));
    }

    public Mono<ProductMedia> update(UUID actor, UUID productId, UUID mediaId, String altText, Boolean main) {
        return owned(productId, mediaId).flatMap(current -> {
            var alt = altText == null ? current.altText() : cleanAlt(altText);
            var becomesMain = Boolean.TRUE.equals(main);
            if (Boolean.FALSE.equals(main) && current.main()) {
                return Mono.<ProductMedia>error(new MediaRejectedException("Choose another photo as the main photo instead."));
            }
            return tx.transactional(set(productId, current.scope()).collectList().flatMap(all -> {
                var changes = new java.util.TreeMap<String, Change>();
                if (!java.util.Objects.equals(alt, current.altText())) {
                    changes.put("altText", new Change(current.altText(), alt));
                }
                var updates = new ArrayList<ProductMedia>();
                for (var m : all) {
                    var isMain = becomesMain ? m.id().equals(mediaId) : m.main();
                    var next = m.id().equals(mediaId) ? m.with(alt, m.displayOrder(), isMain) : m.with(m.altText(), m.displayOrder(), isMain);
                    if (m.main() != isMain) {
                        changes.put(m.id().equals(mediaId) ? "mainPhoto" : "mainPhotoWas", new Change(String.valueOf(m.main()), String.valueOf(isMain)));
                    }
                    updates.add(next);
                }
                var action = becomesMain && !current.main() ? Action.PRIMARY_IMAGE_CHANGED : Action.IMAGE_UPDATED;
                if (changes.isEmpty()) {
                    return Mono.just(current);
                }
                return Flux.fromIterable(updates).concatMap(media::update).then(rebuild(productId, current.scope()))
                    .then(products.record(actor, productId, action, withPhoto(changes, mediaId)))
                    .thenReturn(updates.stream().filter(u -> u.id().equals(mediaId)).findFirst().orElse(current));
            }));
        });
    }

    /** Sets the order of a set of photos; {@code orderedIds} must list exactly the photos in the set. */
    public Mono<List<ProductMedia>> reorder(UUID actor, UUID productId, Scope scope, List<UUID> orderedIds) {
        return products.find(productId).then(tx.transactional(set(productId, scope).collectList().flatMap(all -> {
            var ids = all.stream().map(ProductMedia::id).toList();
            if (orderedIds.size() != ids.size() || !new java.util.HashSet<>(orderedIds).equals(new java.util.HashSet<>(ids))) {
                return Mono.<List<ProductMedia>>error(new MediaRejectedException("The photo list changed while you were reordering. Please reload and try again."));
            }
            var byId = new java.util.HashMap<UUID, ProductMedia>();
            all.forEach(m -> byId.put(m.id(), m));
            var updated = new ArrayList<ProductMedia>();
            for (int i = 0; i < orderedIds.size(); i++) {
                var m = byId.get(orderedIds.get(i));
                updated.add(m.with(m.altText(), i, m.main()));
            }
            if (ids.equals(orderedIds)) {
                return Mono.just(all);
            }
            return Flux.fromIterable(updated).concatMap(media::update).then(rebuild(productId, scope))
                .then(products.record(actor, productId, Action.IMAGE_UPDATED,
                    Map.of("photoOrder", new Change(String.join(",", ids.stream().map(UUID::toString).toList()), String.join(",", orderedIds.stream().map(UUID::toString).toList())))))
                .thenReturn(updated);
        })));
    }

    public Mono<Void> delete(UUID actor, UUID productId, UUID mediaId) {
        return owned(productId, mediaId).flatMap(current -> tx.transactional(media.delete(mediaId)
                .then(set(productId, current.scope()).collectList().flatMap(rest -> {
                    // The main photo was removed: the first remaining one takes over so the product always has a main photo.
                    if (current.main() && !rest.isEmpty()) {
                        return media.update(rest.get(0).with(rest.get(0).altText(), rest.get(0).displayOrder(), true));
                    }
                    return Mono.<Void>empty();
                }))
                .then(rebuild(productId, current.scope()))
                .then(products.record(actor, productId, Action.IMAGE_REMOVED, Map.of("photo", new Change(describe(current), null)))))
            .then(deleteAll(current)));
    }

    /** Reads one picture for serving; empty when the id is unknown. */
    public Mono<Served> serve(UUID mediaId, ImageProcessor.Size size) {
        return media.find(mediaId).flatMap(m -> storage.get(m.key(size)).map(bytes -> new Served(bytes, m.contentType())));
    }

    public record Served(byte[] bytes, String contentType) {
    }

    // ---- internals ----

    private Flux<ProductMedia> set(UUID productId, Scope scope) {
        return scope == Scope.FAMILY ? media.familyPhotos(productId) : media.variantPhotos(productId);
    }

    private Mono<ProductMedia> owned(UUID productId, UUID mediaId) {
        return products.find(productId).then(Flux.concat(media.familyPhotos(productId), media.variantPhotos(productId))
            .filter(m -> m.id().equals(mediaId)).next()
            .switchIfEmpty(Mono.error(new MediaNotFoundException("That photo was not found on this product."))));
    }

    /** The shop list of every product affected by a change to this set. */
    private Mono<Void> rebuild(UUID productId, Scope scope) {
        var affected = scope == Scope.FAMILY ? media.familyMembers(productId) : Flux.just(productId);
        return affected.concatMap(this::rebuildOne).then();
    }

    private Mono<Void> rebuildOne(UUID productId) {
        return media.variantPhotos(productId).collectList().flatMap(own -> own.isEmpty() ? media.familyPhotos(productId).collectList() : Mono.just(own))
            .flatMap(effective -> media.project(productId, effective.stream()
                .sorted(Comparator.comparing((ProductMedia m) -> !m.main()).thenComparingInt(ProductMedia::displayOrder)).toList()));
    }

    private Mono<ImageProcessor.Processed> process(byte[] original) {
        return Mono.fromCallable(() -> {
            if (!processing.tryAcquire(15, TimeUnit.SECONDS)) {
                throw new MediaBusyException();
            }
            try {
                return ImageProcessor.process(original);
            } finally {
                processing.release();
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private Mono<Void> storeAll(ProductMedia row, ImageProcessor.Processed processed) {
        return Flux.fromArray(ImageProcessor.Size.values()).concatMap(size -> storage.put(row.key(size), processed.sizes().get(size), row.contentType())).then();
    }

    private Mono<Void> deleteAll(ProductMedia row) {
        return Flux.fromArray(ImageProcessor.Size.values()).concatMap(size -> storage.delete(row.key(size))
                .onErrorResume(e -> {
                    log.warn("Could not remove stored photo {}; the cleanup job will retry", row.key(size));
                    return Mono.empty();
                })).then();
    }

    private static Map<String, Change> withPhoto(Map<String, Change> changes, UUID mediaId) {
        var all = new java.util.TreeMap<>(changes);
        all.put("photo", new Change(mediaId.toString(), mediaId.toString()));
        return all;
    }

    private static String describe(ProductMedia m) {
        return m.id() + " (" + (m.scope() == Scope.FAMILY ? "all sizes" : "this size only") + ")";
    }

    private static String cleanAlt(String alt) {
        if (alt == null) {
            return null;
        }
        var trimmed = alt.strip().replaceAll("\\p{Cntrl}", " ");
        if (trimmed.length() > MAX_ALT_LENGTH) {
            throw new MediaRejectedException("The photo description is too long (200 characters at most).");
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    public static class MediaNotFoundException extends RuntimeException {
        public MediaNotFoundException(String message) {
            super(message);
        }
    }

    /** Too many pictures are being processed at once. */
    public static class MediaBusyException extends RuntimeException {
        public MediaBusyException() {
            super("The server is busy processing other photos. Please try again in a moment.");
        }
    }
}
