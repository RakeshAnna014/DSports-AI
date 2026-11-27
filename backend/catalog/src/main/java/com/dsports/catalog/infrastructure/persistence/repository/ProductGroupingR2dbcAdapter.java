package com.dsports.catalog.infrastructure.persistence.repository;

import com.dsports.catalog.application.port.ProductGroupingRepository;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

public class ProductGroupingR2dbcAdapter implements ProductGroupingRepository {

    private final DatabaseClient db;
    private final TransactionalOperator tx;

    public ProductGroupingR2dbcAdapter(DatabaseClient db, TransactionalOperator tx) {
        this.db = db;
        this.tx = tx;
    }

    @Override
    public Mono<Void> saveVariant(Variant variant) {
        var spec = db.sql("""
                INSERT INTO product_variants (product_id, family_id, variant_label) VALUES (:p, :f, :l)
                ON CONFLICT (product_id) DO UPDATE SET family_id = EXCLUDED.family_id, variant_label = EXCLUDED.variant_label""")
            .bind("p", variant.productId()).bind("f", variant.familyId());
        return (variant.label() == null ? spec.bindNull("l", String.class) : spec.bind("l", variant.label())).fetch().rowsUpdated().then();
    }

    @Override
    public Mono<Variant> findVariant(UUID productId) {
        return db.sql("SELECT product_id, family_id, variant_label FROM product_variants WHERE product_id = :p")
            .bind("p", productId).map((r, m) -> new Variant(r.get("product_id", UUID.class), r.get("family_id", UUID.class), r.get("variant_label", String.class))).one();
    }

    @Override
    public Flux<Variant> familyOf(UUID productId) {
        return db.sql("""
                SELECT v.product_id, v.family_id, v.variant_label FROM product_variants v
                WHERE v.family_id = (SELECT family_id FROM product_variants WHERE product_id = :p) ORDER BY v.created_at, v.product_id""")
            .bind("p", productId).map((r, m) -> new Variant(r.get("product_id", UUID.class), r.get("family_id", UUID.class), r.get("variant_label", String.class))).all();
    }

    @Override
    public Mono<List<String>> tags(UUID productId) {
        return db.sql("SELECT tag FROM product_tags WHERE product_id = :p ORDER BY tag").bind("p", productId)
            .map((r, m) -> r.get("tag", String.class)).all().collectList();
    }

    @Override
    public Mono<Void> replaceTags(UUID productId, List<String> tags) {
        var insert = Flux.fromIterable(tags).concatMap(tag ->
            db.sql("INSERT INTO product_tags (product_id, tag) VALUES (:p, :t)").bind("p", productId).bind("t", tag).fetch().rowsUpdated()).then();
        return tx.transactional(db.sql("DELETE FROM product_tags WHERE product_id = :p").bind("p", productId).fetch().rowsUpdated().then(insert));
    }
}
