package com.dsports.productadmin;

import com.dsports.catalog.application.command.CreateProductCommand;
import com.dsports.catalog.application.result.ProductAuditEntry.Action;
import com.dsports.catalog.application.result.ProductAuditEntry.Change;
import com.dsports.catalog.application.result.ProductResult;
import com.dsports.catalog.application.usecase.AuditedProductAdmin;
import com.dsports.catalog.application.usecase.SuggestIdentifiersUseCase;
import com.dsports.inventory.application.command.CreateInventoryCommand;
import com.dsports.inventory.application.usecase.CreateInventoryUseCase;
import com.dsports.pricing.application.command.ActivatePriceCommand;
import com.dsports.pricing.application.command.CreatePriceCommand;
import com.dsports.pricing.application.command.UpdatePriceCommand;
import com.dsports.pricing.application.result.PriceResult;
import com.dsports.pricing.application.usecase.ActivatePriceUseCase;
import com.dsports.pricing.application.usecase.CreatePriceUseCase;
import com.dsports.pricing.application.usecase.GetPricesUseCase;
import com.dsports.pricing.application.usecase.UpdatePriceUseCase;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * What a catalog manager may do about money and stock, and only through the product wizard:
 * set the price and MRP when a product is created and change them later (both audited, MRP never below the price), and set the
 * STARTING stock once, at creation. There is deliberately no way here to change stock afterwards: that stays with administrators
 * through the inventory module, and the general /prices and /inventory routes stay administrator-only.
 * Everything a creation does (product, price, stock, their audit records) happens in one transaction: all of it or none of it.
 */
public class ProductWizardService {

    static final int MAX_STARTING_STOCK = 100_000;
    static final BigDecimal MAX_PRICE = new BigDecimal("9999999.99");
    static final int DEFAULT_REORDER_LEVEL = 5;

    private final AuditedProductAdmin products;
    private final SuggestIdentifiersUseCase identifiers;
    private final CreatePriceUseCase createPrice;
    private final ActivatePriceUseCase activatePrice;
    private final UpdatePriceUseCase updatePrice;
    private final GetPricesUseCase getPrices;
    private final CreateInventoryUseCase createInventory;
    private final TransactionalOperator tx;
    private final UUID defaultWarehouse;
    private final String currency;

    public ProductWizardService(AuditedProductAdmin products, SuggestIdentifiersUseCase identifiers, CreatePriceUseCase createPrice,
                                ActivatePriceUseCase activatePrice, UpdatePriceUseCase updatePrice, GetPricesUseCase getPrices,
                                CreateInventoryUseCase createInventory, TransactionalOperator tx, UUID defaultWarehouse, String currency) {
        this.products = products;
        this.identifiers = identifiers;
        this.createPrice = createPrice;
        this.activatePrice = activatePrice;
        this.updatePrice = updatePrice;
        this.getPrices = getPrices;
        this.createInventory = createInventory;
        this.tx = tx;
        this.defaultWarehouse = defaultWarehouse;
        this.currency = currency;
    }

    /** {@code familyId} is null for a brand-new item, or the family of the item this is another size/weight/colour of. */
    public record NewProduct(String name, String description, UUID brandId, UUID categoryId, UUID sportId, String variantLabel, String sku,
                             BigDecimal mrp, BigDecimal sellingPrice, int startingStock, Integer reorderLevel, UUID familyId) {
    }

    /** Another size / weight / colour of an existing product: same facts, its own SKU, price and starting stock. */
    public record NewVariant(String variantLabel, String sku, BigDecimal mrp, BigDecimal sellingPrice, int startingStock, Integer reorderLevel) {
    }

    public Mono<Created> addVariant(UUID actor, UUID sourceProductId, NewVariant v) {
        return Mono.defer(() -> {
            if (v.variantLabel() == null || v.variantLabel().isBlank()) {
                throw bad("Say which size, weight or colour this one is.");
            }
            return products.find(sourceProductId).flatMap(source ->
                products.variantOf(sourceProductId).map(java.util.Optional::of).defaultIfEmpty(java.util.Optional.empty())
                    .flatMap(existing -> existing.map(x -> Mono.just(x.familyId()))
                        .orElseGet(() -> products.setVariant(actor, sourceProductId, null, null).map(x -> x.familyId())))
                    .flatMap(familyId -> createDraft(actor, new NewProduct(source.name(), source.description(), source.brandId(), source.categoryId(),
                        source.sportId(), v.variantLabel(), v.sku(), v.mrp(), v.sellingPrice(), v.startingStock(), v.reorderLevel(), familyId))));
        });
    }

    public record Created(ProductResult product, PriceView price, int startingStock, UUID warehouseId) {
    }

    public record PriceView(UUID productId, BigDecimal mrp, BigDecimal sellingPrice, String currency) {
        static PriceView of(PriceResult p) {
            return new PriceView(p.productId(), p.mrp(), p.sellingPrice(), p.currency());
        }
    }

    public UUID defaultWarehouse() {
        return defaultWarehouse;
    }

    public Mono<String> suggestSku(String name, String variantLabel) {
        return identifiers.suggestSku(name, variantLabel);
    }

    public Mono<Created> createDraft(UUID actor, NewProduct request) {
        return Mono.defer(() -> {
            validatePrices(request.mrp(), request.sellingPrice());
            validateStock(request.startingStock());
            var skuMono = request.sku() == null || request.sku().isBlank() ? identifiers.suggestSku(request.name(), request.variantLabel()) : Mono.just(request.sku().trim());
            return Mono.zip(skuMono, identifiers.suggestSlug(request.name())).flatMap(ids ->
                tx.transactional(products.createDraft(actor, new CreateProductCommand(ids.getT1(), request.name(), ids.getT2(), request.description(),
                        request.brandId(), request.categoryId(), request.sportId(), null, null, null, null, null, null))
                    .flatMap(product -> products.setVariant(actor, product.id(), request.familyId(), request.variantLabel())
                        .then(setFirstPrice(actor, product.id(), request.mrp(), request.sellingPrice()))
                        .flatMap(price -> setStartingStock(actor, product.id(), request.startingStock(), request.reorderLevel())
                            .thenReturn(new Created(product, price, request.startingStock(), defaultWarehouse))))));
        });
    }

    /** A copy to start from: a new DRAFT with a new SKU, the same facts and price, no photos and no stock; the copy is its own item, not a variant. */
    public Mono<Created> duplicate(UUID actor, UUID sourceProductId) {
        return products.find(sourceProductId).flatMap(source -> activePrice(sourceProductId)
            .switchIfEmpty(Mono.error(bad("Set a price on this product before copying it.")))
            .flatMap(price -> createDraft(actor, new NewProduct(source.name() + " (copy)", source.description(), source.brandId(), source.categoryId(),
                source.sportId(), null, null, price.mrp(), price.sellingPrice(), 0, null, null))));
    }

    public record VariantView(UUID productId, String label, String sku, String status, PriceView price) {
    }

    public Flux<VariantView> variants(UUID productId) {
        return products.family(productId).concatMap(v -> products.find(v.productId()).flatMap(p ->
            currentPrice(p.id()).map(java.util.Optional::of).defaultIfEmpty(java.util.Optional.empty())
                .map(price -> new VariantView(p.id(), v.label(), p.sku(), p.status(), price.orElse(null)))));
    }

    public Mono<List<String>> tags(UUID productId) {
        return products.find(productId).then(products.tags(productId));
    }

    public Mono<List<String>> replaceTags(UUID actor, UUID productId, List<String> tags) {
        return products.replaceTags(actor, productId, tags);
    }

    public Mono<PriceView> currentPrice(UUID productId) {
        return activePrice(productId).map(PriceView::of);
    }

    /** Edits the live price; the change (and who made it) is audited as before and after. */
    public Mono<PriceView> changePrice(UUID actor, UUID productId, BigDecimal mrp, BigDecimal sellingPrice) {
        return Mono.defer(() -> {
            validatePrices(mrp, sellingPrice);
            return tx.transactional(activePrice(productId)
                .flatMap(current -> {
                    if (current.mrp().compareTo(mrp) == 0 && current.sellingPrice().compareTo(sellingPrice) == 0) {
                        return Mono.just(PriceView.of(current));
                    }
                    return updatePrice.execute(new UpdatePriceCommand(current.id(), mrp, sellingPrice, null, null))
                        .flatMap(updated -> recordPrice(actor, productId, current.mrp(), current.sellingPrice(), updated.mrp(), updated.sellingPrice())
                            .thenReturn(PriceView.of(updated)));
                })
                .switchIfEmpty(Mono.defer(() -> setFirstPrice(actor, productId, mrp, sellingPrice))));
        });
    }

    private Mono<PriceResult> activePrice(UUID productId) {
        return getPrices.execute(com.dsports.pricing.domain.model.ProductId.fromUUID(productId))
            .filter(p -> "ACTIVE".equals(p.status()) && currency.equals(p.currency()))
            .next();
    }

    private Mono<PriceView> setFirstPrice(UUID actor, UUID productId, BigDecimal mrp, BigDecimal sellingPrice) {
        return createPrice.execute(new CreatePriceCommand(productId, mrp, sellingPrice, currency, null, null))
            .flatMap(created -> activatePrice.execute(new ActivatePriceCommand(created.id())))
            .flatMap(active -> recordPrice(actor, productId, null, null, active.mrp(), active.sellingPrice()).thenReturn(PriceView.of(active)));
    }

    private Mono<Void> recordPrice(UUID actor, UUID productId, BigDecimal oldMrp, BigDecimal oldSelling, BigDecimal newMrp, BigDecimal newSelling) {
        var changes = new TreeMap<String, Change>();
        if (oldMrp == null || oldMrp.compareTo(newMrp) != 0) {
            changes.put("mrp", new Change(money(oldMrp), money(newMrp)));
        }
        if (oldSelling == null || oldSelling.compareTo(newSelling) != 0) {
            changes.put("sellingPrice", new Change(money(oldSelling), money(newSelling)));
        }
        changes.put("currency", new Change(currency, currency));
        return products.record(actor, productId, Action.PRICE_CHANGED, changes);
    }

    private Mono<Void> setStartingStock(UUID actor, UUID productId, int quantity, Integer reorderLevel) {
        return createInventory.execute(new CreateInventoryCommand(productId, defaultWarehouse, quantity, reorderLevel == null ? DEFAULT_REORDER_LEVEL : reorderLevel))
            .then(products.record(actor, productId, Action.STARTING_STOCK_SET,
                Map.of("quantity", new Change(null, String.valueOf(quantity)), "warehouse", new Change(null, defaultWarehouse.toString()))));
    }

    private static String money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static void validatePrices(BigDecimal mrp, BigDecimal sellingPrice) {
        if (mrp == null || sellingPrice == null) {
            throw bad("Enter both the price and the MRP.");
        }
        if (sellingPrice.signum() <= 0) {
            throw bad("The price must be more than zero.");
        }
        if (mrp.compareTo(sellingPrice) < 0) {
            throw bad("The MRP cannot be lower than the selling price.");
        }
        if (mrp.compareTo(MAX_PRICE) > 0) {
            throw bad("That MRP is higher than the system allows.");
        }
    }

    private static void validateStock(int startingStock) {
        if (startingStock < 0 || startingStock > MAX_STARTING_STOCK) {
            throw bad("Starting stock must be between 0 and " + MAX_STARTING_STOCK + ".");
        }
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
