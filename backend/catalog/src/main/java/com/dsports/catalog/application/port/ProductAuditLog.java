package com.dsports.catalog.application.port;

import com.dsports.catalog.application.result.ProductAuditEntry;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Append-only record of staff changes to products. There is deliberately no update or delete. */
public interface ProductAuditLog {

    Mono<Void> record(ProductAuditEntry entry);

    /** Most recent first. */
    Flux<ProductAuditEntry> forProduct(UUID productId, int limit);

    /** Most recent first, across all products. */
    Flux<ProductAuditEntry> recent(int limit);
}
