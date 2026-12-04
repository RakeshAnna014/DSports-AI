package com.dsports.catalog.infrastructure.persistence.repository;

import com.dsports.catalog.application.port.ProductAuditLog;
import com.dsports.catalog.application.result.ProductAuditEntry;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.r2dbc.spi.Row;
import org.springframework.r2dbc.core.DatabaseClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Direct SQL over {@code catalog_audit_log}: insert and read only. */
public class ProductAuditR2dbcAdapter implements ProductAuditLog {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, ProductAuditEntry.Change>> CHANGES = new TypeReference<>() { };
    private static final int MAX_LIMIT = 500;

    private final DatabaseClient db;

    public ProductAuditR2dbcAdapter(DatabaseClient db) {
        this.db = db;
    }

    @Override
    public Mono<Void> record(ProductAuditEntry entry) {
        return Mono.fromCallable(() -> JSON.writeValueAsString(entry.changes()))
            .flatMap(json -> db.sql("""
                    INSERT INTO catalog_audit_log (id, product_id, actor_id, action, changes, occurred_at)
                    VALUES (:id, :product, :actor, :action, :changes, :at)""")
                .bind("id", entry.id()).bind("product", entry.productId()).bind("actor", entry.actorId())
                .bind("action", entry.action().name()).bind("changes", json).bind("at", entry.occurredAt())
                .fetch().rowsUpdated())
            .then();
    }

    @Override
    public Flux<ProductAuditEntry> forProduct(UUID productId, int limit) {
        return db.sql("SELECT id, product_id, actor_id, action, changes, occurred_at FROM catalog_audit_log WHERE product_id = :id ORDER BY occurred_at DESC, seq DESC LIMIT :limit")
            .bind("id", productId).bind("limit", clamp(limit))
            .map((row, meta) -> entry(row)).all();
    }

    @Override
    public Flux<ProductAuditEntry> recent(int limit) {
        return db.sql("SELECT id, product_id, actor_id, action, changes, occurred_at FROM catalog_audit_log ORDER BY occurred_at DESC, seq DESC LIMIT :limit")
            .bind("limit", clamp(limit))
            .map((row, meta) -> entry(row)).all();
    }

    private static int clamp(int limit) {
        return Math.max(1, Math.min(limit, MAX_LIMIT));
    }

    private static ProductAuditEntry entry(Row row) {
        try {
            return new ProductAuditEntry(row.get("id", UUID.class), row.get("product_id", UUID.class), row.get("actor_id", UUID.class),
                ProductAuditEntry.Action.valueOf(row.get("action", String.class)),
                JSON.readValue(row.get("changes", String.class), CHANGES), row.get("occurred_at", Instant.class));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unreadable audit record " + row.get("id", UUID.class), e);
        }
    }
}
