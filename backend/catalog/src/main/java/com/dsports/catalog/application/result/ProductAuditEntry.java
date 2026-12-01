package com.dsports.catalog.application.result;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** One audited change to a product: who did what, and the before and after of each field that changed. */
public record ProductAuditEntry(
    UUID id,
    UUID productId,
    UUID actorId,
    Action action,
    Map<String, Change> changes,
    Instant occurredAt
) {

    public enum Action {
        CREATED, UPDATED, PUBLISHED, ARCHIVED, PRICE_CHANGED, STARTING_STOCK_SET,
        IMAGE_ADDED, IMAGE_REMOVED, IMAGE_UPDATED, PRIMARY_IMAGE_CHANGED, ATTRIBUTES_CHANGED, TAGS_CHANGED, VARIANT_SET
    }

    /** Text before and after; {@code null} means "not set". */
    public record Change(String before, String after) {}

    public static ProductAuditEntry of(UUID productId, UUID actorId, Action action, Map<String, Change> changes, Instant at) {
        return new ProductAuditEntry(UUID.randomUUID(), productId, actorId, action, Map.copyOf(changes), at);
    }
}
