package com.dsports.catalog.application.usecase;

import com.dsports.catalog.application.port.ProductRepository;
import com.dsports.catalog.domain.model.SKU;
import com.dsports.catalog.domain.model.Slug;
import reactor.core.publisher.Mono;

import java.util.Locale;

/** Staff never type a SKU or a web address: both are suggested from the name and are guaranteed unused. */
public class SuggestIdentifiersUseCase {

    private static final int MAX_SKU = 50;
    private static final int MAX_SLUG = 150;
    private static final int MAX_TRIES = 200;

    private final ProductRepository productRepository;

    public SuggestIdentifiersUseCase(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    /** E.g. "Willow Bat" + "Size 5" gives WILLOW-BAT-SIZE-5, or WILLOW-BAT-SIZE-5-2 when that is taken. */
    public Mono<String> suggestSku(String name, String variantLabel) {
        var base = skuBase(name, variantLabel);
        return firstFree(base, MAX_SKU, candidate -> productRepository.existsBySku(SKU.from(candidate)));
    }

    public Mono<String> suggestSlug(String name) {
        var base = Slug.from(name == null || name.isBlank() ? "product" : name).value();
        return firstFree(base, MAX_SLUG, candidate -> productRepository.existsBySlug(Slug.from(candidate)));
    }

    static String skuBase(String name, String variantLabel) {
        var joined = ((name == null ? "" : name) + " " + (variantLabel == null ? "" : variantLabel)).trim();
        var cleaned = joined.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "-").replaceAll("^-|-$", "");
        return cleaned.isEmpty() ? "PRODUCT" : cleaned;
    }

    private static Mono<String> firstFree(String base, int maxLength, java.util.function.Function<String, Mono<Boolean>> exists) {
        return tryFrom(base, maxLength, exists, 1);
    }

    private static Mono<String> tryFrom(String base, int maxLength, java.util.function.Function<String, Mono<Boolean>> exists, int attempt) {
        var suffix = attempt == 1 ? "" : "-" + attempt;
        var stem = base.length() + suffix.length() > maxLength ? base.substring(0, maxLength - suffix.length()) : base;
        var candidate = stem + suffix;
        if (attempt > MAX_TRIES) {
            return Mono.error(new IllegalStateException("No free identifier found for " + base));
        }
        return exists.apply(candidate).flatMap(taken -> taken ? tryFrom(base, maxLength, exists, attempt + 1) : Mono.just(candidate));
    }
}
