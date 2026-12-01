package com.dsports.catalog.media;

import io.r2dbc.spi.Row;
import org.springframework.r2dbc.core.DatabaseClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Direct SQL over {@code product_media} and the shop's {@code product_images} list. */
public class ProductMediaR2dbcAdapter implements ProductMediaRepository {

    static final String URL_PREFIX = "/api/media/";
    private static final String COLUMNS = "id, product_id, scope, content_type, width, height, size_bytes, alt_text, display_order, is_main, created_by, created_at";
    private static final String MEMBERS = "SELECT product_id FROM product_variants WHERE family_id = (SELECT family_id FROM product_variants WHERE product_id = :p)";

    private final DatabaseClient db;

    public ProductMediaR2dbcAdapter(DatabaseClient db) {
        this.db = db;
    }

    @Override
    public Mono<Void> insert(ProductMedia m) {
        var spec = db.sql("INSERT INTO product_media (" + COLUMNS + ") VALUES (:id, :p, :scope, :ct, :w, :h, :size, :alt, :ord, :main, :by, :at)")
            .bind("id", m.id()).bind("p", m.productId()).bind("scope", m.scope().name()).bind("ct", m.contentType())
            .bind("w", m.width()).bind("h", m.height()).bind("size", m.sizeBytes()).bind("ord", m.displayOrder())
            .bind("main", m.main()).bind("by", m.createdBy()).bind("at", m.createdAt());
        return (m.altText() == null ? spec.bindNull("alt", String.class) : spec.bind("alt", m.altText())).fetch().rowsUpdated().then();
    }

    @Override
    public Mono<Void> update(ProductMedia m) {
        var spec = db.sql("UPDATE product_media SET alt_text = :alt, display_order = :ord, is_main = :main WHERE id = :id")
            .bind("id", m.id()).bind("ord", m.displayOrder()).bind("main", m.main());
        return (m.altText() == null ? spec.bindNull("alt", String.class) : spec.bind("alt", m.altText())).fetch().rowsUpdated().then();
    }

    @Override
    public Mono<Void> delete(UUID id) {
        return db.sql("DELETE FROM product_media WHERE id = :id").bind("id", id).fetch().rowsUpdated().then();
    }

    @Override
    public Mono<ProductMedia> find(UUID id) {
        return db.sql("SELECT " + COLUMNS + " FROM product_media WHERE id = :id").bind("id", id).map((r, md) -> map(r)).one();
    }

    @Override
    public Flux<ProductMedia> familyPhotos(UUID productId) {
        return db.sql("SELECT " + COLUMNS + " FROM product_media WHERE scope = 'FAMILY' AND product_id IN (" + MEMBERS + " UNION SELECT :p) ORDER BY display_order, created_at, id")
            .bind("p", productId).map((r, md) -> map(r)).all();
    }

    @Override
    public Flux<ProductMedia> variantPhotos(UUID productId) {
        return db.sql("SELECT " + COLUMNS + " FROM product_media WHERE scope = 'VARIANT' AND product_id = :p ORDER BY display_order, created_at, id")
            .bind("p", productId).map((r, md) -> map(r)).all();
    }

    @Override
    public Flux<UUID> familyMembers(UUID productId) {
        return db.sql(MEMBERS + " UNION SELECT :p").bind("p", productId).map((r, md) -> r.get("product_id", UUID.class)).all();
    }

    @Override
    public Mono<Void> project(UUID productId, List<ProductMedia> photos) {
        var clear = photos.isEmpty()
            ? db.sql("DELETE FROM product_images WHERE product_id = :p AND url LIKE :prefix").bind("p", productId).bind("prefix", URL_PREFIX + "%")
            : db.sql("DELETE FROM product_images WHERE product_id = :p").bind("p", productId);
        var inserts = Flux.range(0, photos.size()).concatMap(i -> {
            var photo = photos.get(i);
            // A photo shared by several products needs a distinct row id per product; derive it so the same pair always gives the same id.
            var rowId = UUID.nameUUIDFromBytes((photo.id() + ":" + productId).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return db.sql("INSERT INTO product_images (id, product_id, url, display_order, is_primary) VALUES (:id, :p, :url, :ord, :main)")
                .bind("id", rowId).bind("p", productId).bind("url", URL_PREFIX + photo.id() + "/full").bind("ord", i).bind("main", photo.main()).fetch().rowsUpdated();
        }).then();
        return clear.fetch().rowsUpdated().then(inserts);
    }

    @Override
    public Mono<Set<UUID>> existing(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Mono.just(Set.of());
        }
        return db.sql("SELECT id FROM product_media WHERE id IN (:ids)").bind("ids", ids).map((r, md) -> r.get("id", UUID.class)).all()
            .collect(java.util.stream.Collectors.toSet());
    }

    private static ProductMedia map(Row r) {
        return new ProductMedia(r.get("id", UUID.class), r.get("product_id", UUID.class), ProductMedia.Scope.valueOf(r.get("scope", String.class)),
            r.get("content_type", String.class), r.get("width", Integer.class), r.get("height", Integer.class), r.get("size_bytes", Integer.class),
            r.get("alt_text", String.class), r.get("display_order", Integer.class), Boolean.TRUE.equals(r.get("is_main", Boolean.class)),
            r.get("created_by", UUID.class), r.get("created_at", Instant.class));
    }
}
