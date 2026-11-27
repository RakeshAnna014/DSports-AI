package com.dsports.catalog.application.result;

import com.dsports.catalog.application.result.ProductAuditEntry.Change;

import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Turns two states of a product into the list of fields that changed, as text. */
public final class ProductAuditDiff {

    private ProductAuditDiff() { }

    /** {@code before == null} means the product did not exist yet: every set field is listed. */
    public static Map<String, Change> between(ProductResult before, ProductResult after) {
        var changes = new TreeMap<String, Change>();
        put(changes, "sku", before == null ? null : before.sku(), after.sku());
        put(changes, "name", before == null ? null : before.name(), after.name());
        put(changes, "slug", before == null ? null : before.slug(), after.slug());
        put(changes, "description", before == null ? null : before.description(), after.description());
        put(changes, "brand", before == null ? null : text(before.brandId()), text(after.brandId()));
        put(changes, "category", before == null ? null : text(before.categoryId()), text(after.categoryId()));
        put(changes, "sport", before == null ? null : text(before.sportId()), text(after.sportId()));
        put(changes, "weight", before == null ? null : weight(before), weight(after));
        put(changes, "dimensions", before == null ? null : dimensions(before), dimensions(after));
        put(changes, "status", before == null ? null : before.status(), after.status());
        put(changes, "photos", before == null ? null : photos(before), photos(after));
        return changes;
    }

    private static void put(Map<String, Change> changes, String field, String before, String after) {
        if (!Objects.equals(before, after)) {
            changes.put(field, new Change(before, after));
        }
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    private static String weight(ProductResult p) {
        return p.weight() == null ? null : p.weight().stripTrailingZeros().toPlainString() + " " + p.weightUnit();
    }

    private static String dimensions(ProductResult p) {
        if (p.length() == null && p.width() == null && p.height() == null) {
            return null;
        }
        return p.length() + " x " + p.width() + " x " + p.height() + " " + p.dimensionUnit();
    }

    private static String photos(ProductResult p) {
        if (p.images() == null || p.images().isEmpty()) {
            return "none";
        }
        var main = p.images().stream().filter(ProductImageResult::primary).findFirst().map(ProductImageResult::url).orElse("none");
        return p.images().size() + " (main: " + main + ")";
    }
}
