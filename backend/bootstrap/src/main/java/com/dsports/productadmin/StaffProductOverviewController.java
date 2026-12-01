package com.dsports.productadmin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * The staff product list: one read model over the catalog, prices, stock and photos, so the screen needs a single call and
 * staff see in one row what a product is, whether it is published, its price, its stock and whether stock is low.
 * Read only; it changes nothing and exposes no other module's write path.
 */
@RestController
@RequestMapping(path = "/api/admin/catalog/products", produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasAnyRole('ADMIN', 'CATALOG_MANAGER')")
@Tag(name = "Product wizard")
@SecurityRequirement(name = "bearer-jwt")
public class StaffProductOverviewController {

    static final int MAX_PAGE_SIZE = 100;

    private final DatabaseClient db;
    private final String currency;

    public StaffProductOverviewController(DatabaseClient db, @Value("${app.catalog.currency:INR}") String currency) {
        this.db = db;
        this.currency = currency;
    }

    public record Row(UUID id, String sku, String name, String status, String sport, String brand, String variantLabel,
                      BigDecimal mrp, BigDecimal sellingPrice, Integer availableQuantity, Integer reorderLevel, boolean lowStock,
                      String imageUrl, Instant updatedAt) {
    }

    public record Page(List<Row> items, long total, int page, int size) {
    }

    @GetMapping("/overview")
    @Operation(summary = "Product list for staff",
        description = "Search by name or SKU; filter by status (DRAFT, PUBLISHED, ARCHIVED), sport, brand or low stock. Newest change first. Includes drafts and archived products.")
    public Mono<Page> overview(@RequestParam(required = false) String search, @RequestParam(required = false) String status,
                               @RequestParam(required = false) UUID sportId, @RequestParam(required = false) UUID brandId,
                               @RequestParam(defaultValue = "false") boolean lowStock,
                               @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a page of 1 to " + MAX_PAGE_SIZE + " rows."));
        }
        var dbStatus = dbStatus(status);
        var where = new ArrayList<String>();
        var text = search == null ? "" : search.strip();
        if (text.length() > 100) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "That search is too long."));
        }
        if (!text.isEmpty()) {
            // The default escape character of LIKE is the backslash, so the escaped text below is matched literally.
            where.add("(p.name ILIKE :like OR p.sku ILIKE :like)");
        }
        if (dbStatus != null) {
            where.add("p.status = :status");
        }
        if (sportId != null) {
            where.add("p.sport_id = :sport");
        }
        if (brandId != null) {
            where.add("p.brand_id = :brand");
        }
        if (lowStock) {
            where.add("COALESCE(inv.available - inv.reserved <= inv.reorder, FALSE)");
        }
        var sql = """
            SELECT p.id, p.sku, p.name, p.status, s.name AS sport, b.name AS brand, v.variant_label,
                   pr.mrp, pr.selling_price, inv.available - inv.reserved AS available, inv.reorder,
                   COALESCE(inv.available - inv.reserved <= inv.reorder, FALSE) AS low_stock,
                   img.url AS image_url, p.updated_at, count(*) OVER () AS total
              FROM products p
              JOIN sports s ON s.id = p.sport_id
              JOIN brands b ON b.id = p.brand_id
              LEFT JOIN product_variants v ON v.product_id = p.id
              LEFT JOIN LATERAL (SELECT mrp, selling_price FROM prices
                                  WHERE product_id = p.id AND status = 'ACTIVE' AND currency = :currency
                                  ORDER BY effective_from DESC LIMIT 1) pr ON TRUE
              LEFT JOIN (SELECT product_id, sum(available_quantity) AS available, sum(reserved_quantity) AS reserved, sum(reorder_level) AS reorder
                           FROM inventory GROUP BY product_id) inv ON inv.product_id = p.id
              LEFT JOIN LATERAL (SELECT url FROM product_images WHERE product_id = p.id ORDER BY is_primary DESC, display_order LIMIT 1) img ON TRUE
            """ + (where.isEmpty() ? "" : " WHERE " + String.join(" AND ", where))
            + " ORDER BY p.updated_at DESC, p.id LIMIT :limit OFFSET :offset";
        var spec = db.sql(sql).bind("currency", currency).bind("limit", size).bind("offset", (long) page * size);
        if (!text.isEmpty()) {
            spec = spec.bind("like", "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        if (dbStatus != null) {
            spec = spec.bind("status", dbStatus);
        }
        if (sportId != null) {
            spec = spec.bind("sport", sportId);
        }
        if (brandId != null) {
            spec = spec.bind("brand", brandId);
        }
        long[] total = {0};
        return spec.map((r, m) -> {
                total[0] = r.get("total", Long.class);
                return new Row(r.get("id", UUID.class), r.get("sku", String.class), r.get("name", String.class), shown(r.get("status", String.class)),
                    r.get("sport", String.class), r.get("brand", String.class), r.get("variant_label", String.class),
                    r.get("mrp", BigDecimal.class), r.get("selling_price", BigDecimal.class),
                    r.get("available", Long.class) == null ? null : Math.toIntExact(r.get("available", Long.class)),
                    r.get("reorder", Long.class) == null ? null : Math.toIntExact(r.get("reorder", Long.class)),
                    Boolean.TRUE.equals(r.get("low_stock", Boolean.class)), r.get("image_url", String.class),
                    r.get("updated_at", java.time.LocalDateTime.class).toInstant(ZoneOffset.UTC));
            }).all().collectList()
            .map(items -> new Page(items, items.isEmpty() ? 0 : total[0], page, size));
    }

    /** What staff see is PUBLISHED; the stored word is ACTIVE. */
    private static String shown(String stored) {
        return "ACTIVE".equals(stored) ? "PUBLISHED" : stored;
    }

    private static String dbStatus(String requested) {
        if (requested == null || requested.isBlank()) {
            return null;
        }
        return switch (requested.toUpperCase(Locale.ROOT)) {
            case "DRAFT" -> "DRAFT";
            case "PUBLISHED", "ACTIVE" -> "ACTIVE";
            case "ARCHIVED" -> "ARCHIVED";
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Status must be DRAFT, PUBLISHED or ARCHIVED.");
        };
    }
}
