package com.dsports.catalog.media;

import java.time.Instant;
import java.util.UUID;

/**
 * One uploaded photo (the register entry; the pictures themselves are in {@link MediaStorage}).
 * A FAMILY photo belongs to the product and every other size/weight/colour of its family; a VARIANT photo only to {@code productId}.
 */
public record ProductMedia(UUID id, UUID productId, Scope scope, String contentType, int width, int height, int sizeBytes,
                           String altText, int displayOrder, boolean main, UUID createdBy, Instant createdAt) {

    public enum Scope { FAMILY, VARIANT }

    public String extension() {
        return "image/png".equals(contentType) ? "png" : "jpg";
    }

    public String key(ImageProcessor.Size size) {
        return id + "/" + size.name().toLowerCase() + "." + extension();
    }

    public ProductMedia with(String altText, int displayOrder, boolean main) {
        return new ProductMedia(id, productId, scope, contentType, width, height, sizeBytes, altText, displayOrder, main, createdBy, createdAt);
    }
}
