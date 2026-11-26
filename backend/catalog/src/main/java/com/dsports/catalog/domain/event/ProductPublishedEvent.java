package com.dsports.catalog.domain.event;

import com.dsports.catalog.domain.model.ProductId;
import com.dsports.shared.domain.kernel.DomainEvent;

/** A draft became visible to customers and the assistant. */
public final class ProductPublishedEvent extends DomainEvent {

    private final ProductId productId;

    public ProductPublishedEvent(ProductId productId) {
        this.productId = productId;
    }

    public ProductId productId() { return productId; }
}
