package com.dsports.productadmin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

import java.util.UUID;

/**
 * The other sizes, weights or colours of a published product, for the product page's selector.
 * Public and read only; only PUBLISHED products are listed, so a draft or archived variant never shows.
 */
@RestController
@RequestMapping(path = "/api/catalog/products", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Catalog")
public class PublicVariantsController {

    private final DatabaseClient db;

    public PublicVariantsController(DatabaseClient db) {
        this.db = db;
    }

    public record VariantOption(UUID productId, String label, String sku) {
    }

    @GetMapping("/{id}/variants")
    @Operation(summary = "Sizes, weights or colours of this product",
        description = "Empty when the product has no variants or is not published. Includes the product itself when it is published.")
    public Flux<VariantOption> variants(@PathVariable UUID id) {
        return db.sql("""
                SELECT p.id, v.variant_label, p.sku
                  FROM product_variants v JOIN products p ON p.id = v.product_id
                 WHERE v.family_id = (SELECT family_id FROM product_variants WHERE product_id = :id)
                   AND p.status = 'ACTIVE' AND v.variant_label IS NOT NULL
                   AND EXISTS (SELECT 1 FROM products me WHERE me.id = :id AND me.status = 'ACTIVE')
                 ORDER BY v.created_at, p.id""")
            .bind("id", id)
            .map((r, m) -> new VariantOption(r.get("id", UUID.class), r.get("variant_label", String.class), r.get("sku", String.class)))
            .all();
    }
}
