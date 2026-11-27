package com.dsports.productadmin;

import com.dsports.productadmin.ProductWizardService.Created;
import com.dsports.productadmin.ProductWizardService.NewProduct;
import com.dsports.productadmin.ProductWizardService.PriceView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** The product wizard's money-and-stock steps for administrators and catalog managers. Thin: all rules are in {@link ProductWizardService}. */
@RestController
@RequestMapping(path = "/api/admin/catalog/products", produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasAnyRole('ADMIN', 'CATALOG_MANAGER')")
@Tag(name = "Product wizard")
@SecurityRequirement(name = "bearer-jwt")
public class ProductWizardController {

    private final ProductWizardService wizard;

    public ProductWizardController(ProductWizardService wizard) {
        this.wizard = wizard;
    }

    public record DraftRequest(@NotBlank @Size(max = 200) String name, @Size(max = 2000) String description,
                               @NotNull UUID brandId, @NotNull UUID categoryId, @NotNull UUID sportId,
                               @Size(max = 40) String variantLabel, @Size(max = 50) String sku,
                               @NotNull @DecimalMin("0.00") BigDecimal mrp, @NotNull @DecimalMin("0.01") BigDecimal sellingPrice,
                               @Min(0) @Max(ProductWizardService.MAX_STARTING_STOCK) int startingStock, @Min(0) @Max(100_000) Integer reorderLevel) {
    }

    public record PriceRequest(@NotNull @DecimalMin("0.00") BigDecimal mrp, @NotNull @DecimalMin("0.01") BigDecimal sellingPrice) {
    }

    public record SkuSuggestion(String sku) {
    }

    @PostMapping("/draft")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a draft product with its price and starting stock",
        description = "Saves the product as a DRAFT (invisible to customers and the assistant) with its price/MRP and its starting stock in the default warehouse, all or nothing. A SKU is suggested when none is given.")
    public Mono<Created> createDraft(Authentication authentication, @Valid @RequestBody DraftRequest r) {
        return wizard.createDraft(actor(authentication), new NewProduct(r.name(), r.description(), r.brandId(), r.categoryId(), r.sportId(),
            r.variantLabel(), r.sku(), r.mrp(), r.sellingPrice(), r.startingStock(), r.reorderLevel(), null));
    }

    public record VariantRequest(@NotBlank @Size(max = 40) String variantLabel, @Size(max = 50) String sku,
                                 @NotNull @DecimalMin("0.00") BigDecimal mrp, @NotNull @DecimalMin("0.01") BigDecimal sellingPrice,
                                 @Min(0) @Max(ProductWizardService.MAX_STARTING_STOCK) int startingStock, @Min(0) @Max(100_000) Integer reorderLevel) {
    }

    public record TagsRequest(@NotNull @Size(max = 15) List<@Size(max = 40) String> tags) {
    }

    @PostMapping("/{id}/variants")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Add another size, weight or colour of a product",
        description = "Creates a DRAFT with the same name, brand, category and sport as this product, in the same family, with its own SKU, price and starting stock.")
    public Mono<Created> addVariant(Authentication authentication, @PathVariable UUID id, @Valid @RequestBody VariantRequest r) {
        return wizard.addVariant(actor(authentication), id, new ProductWizardService.NewVariant(r.variantLabel(), r.sku(), r.mrp(), r.sellingPrice(), r.startingStock(), r.reorderLevel()));
    }

    @PostMapping("/{id}/duplicate")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Copy a product as a new draft", description = "Same name (with 'copy'), description, brand, category, sport and price; a new SKU; no photos; no stock.")
    public Mono<Created> duplicate(Authentication authentication, @PathVariable UUID id) {
        return wizard.duplicate(actor(authentication), id);
    }

    @GetMapping("/{id}/variants")
    @Operation(summary = "All variants of this product's family", description = "Each with its label, SKU, status and live price; the product itself is included.")
    public Flux<ProductWizardService.VariantView> variants(@PathVariable UUID id) {
        return wizard.variants(id);
    }

    @GetMapping("/{id}/tags")
    @Operation(summary = "Search tags of a product")
    public Mono<TagsRequest> tags(@PathVariable UUID id) {
        return wizard.tags(id).map(TagsRequest::new);
    }

    @PutMapping("/{id}/tags")
    @Operation(summary = "Replace the search tags of a product", description = "Lower-cased, trimmed, de-duplicated; at most 15 of 2-40 letters, digits, spaces or hyphens. The change is audited.")
    public Mono<TagsRequest> replaceTags(Authentication authentication, @PathVariable UUID id, @Valid @RequestBody TagsRequest r) {
        return wizard.replaceTags(actor(authentication), id, r.tags()).map(TagsRequest::new);
    }

    @GetMapping("/sku-suggestion")
    @Operation(summary = "Suggest an unused SKU from the product name and variant")
    public Mono<SkuSuggestion> suggestSku(@RequestParam String name, @RequestParam(required = false) String variantLabel) {
        return wizard.suggestSku(name, variantLabel).map(SkuSuggestion::new);
    }

    @GetMapping("/{id}/price")
    @Operation(summary = "The live price and MRP of a product")
    public Mono<PriceView> price(@PathVariable UUID id) {
        return wizard.currentPrice(id).switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "This product has no price yet.")));
    }

    @PutMapping("/{id}/price")
    @Operation(summary = "Change the price and MRP of a product", description = "MRP can never be lower than the selling price. The change is audited with the old and new values.")
    public Mono<PriceView> changePrice(Authentication authentication, @PathVariable UUID id, @Valid @RequestBody PriceRequest r) {
        return wizard.changePrice(actor(authentication), id, r.mrp(), r.sellingPrice());
    }

    private static UUID actor(Authentication authentication) {
        if (authentication == null || authentication.getPrincipal() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not authenticated");
        }
        return UUID.fromString(authentication.getPrincipal().toString());
    }
}
