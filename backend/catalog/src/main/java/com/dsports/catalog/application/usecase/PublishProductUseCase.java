package com.dsports.catalog.application.usecase;

import com.dsports.catalog.application.port.ProductRepository;
import com.dsports.catalog.application.result.ProductResult;
import com.dsports.catalog.application.result.ProductResultMapper;
import com.dsports.catalog.domain.exception.CatalogDomainException;
import com.dsports.catalog.domain.exception.CatalogErrorCode;
import com.dsports.catalog.domain.model.ProductId;
import reactor.core.publisher.Mono;

/** DRAFT to published (ACTIVE): from now on customers and the shopping assistant can see the product. */
public class PublishProductUseCase {

    private final ProductRepository productRepository;

    public PublishProductUseCase(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    public Mono<ProductResult> execute(ProductId id) {
        return productRepository.findById(id)
                .switchIfEmpty(Mono.error(new CatalogDomainException(CatalogErrorCode.PRODUCT_NOT_FOUND,
                        "Product not found: " + id)))
                .flatMap(product -> {
                    try {
                        product.publish();
                    } catch (IllegalStateException e) {
                        return Mono.error(new CatalogDomainException(CatalogErrorCode.ARCHIVED_ENTITY, e.getMessage()));
                    }
                    return productRepository.save(product).thenReturn(ProductResultMapper.toResult(product));
                });
    }
}
