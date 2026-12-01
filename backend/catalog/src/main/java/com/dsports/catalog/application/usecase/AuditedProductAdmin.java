package com.dsports.catalog.application.usecase;

import com.dsports.catalog.application.command.AddProductImageCommand;
import com.dsports.catalog.application.command.ArchiveProductCommand;
import com.dsports.catalog.application.command.ChangePrimaryImageCommand;
import com.dsports.catalog.application.command.CreateProductCommand;
import com.dsports.catalog.application.command.RemoveProductImageCommand;
import com.dsports.catalog.application.command.UpdateProductCommand;
import com.dsports.catalog.application.port.ProductAuditLog;
import com.dsports.catalog.application.port.ProductGroupingRepository;
import com.dsports.catalog.application.port.ProductGroupingRepository.Variant;
import com.dsports.catalog.domain.exception.CatalogDomainException;
import com.dsports.catalog.domain.exception.CatalogErrorCode;
import com.dsports.catalog.application.result.ProductAuditDiff;
import com.dsports.catalog.application.result.ProductAuditEntry;
import com.dsports.catalog.application.result.ProductAuditEntry.Action;
import com.dsports.shared.application.outbox.OutboxMessage;
import com.dsports.shared.application.outbox.OutboxMessageTypes;
import com.dsports.shared.application.outbox.OutboxWriter;
import com.dsports.catalog.application.result.ProductAuditEntry.Change;
import com.dsports.catalog.application.result.ProductResult;
import com.dsports.catalog.domain.model.ProductId;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;

/**
 * Every product change a staff member can make, with its audit record written in the same transaction:
 * if the audit record cannot be saved the change is rolled back, so nothing is ever changed unrecorded.
 * The plain use cases stay unaware of who is acting; this class adds the actor and the before/after.
 */
public class AuditedProductAdmin {

    private final CreateProductUseCase create;
    private final UpdateProductUseCase update;
    private final PublishProductUseCase publish;
    private final ArchiveProductUseCase archive;
    private final AddImageUseCase addImage;
    private final RemoveImageUseCase removeImage;
    private final ChangePrimaryImageUseCase changePrimary;
    private final ProductAttributesUseCase attributes;
    private final GetProductUseCase get;
    private final ProductAuditLog audit;
    private final ProductGroupingRepository grouping;
    private final TransactionalOperator tx;
    private final Clock clock;
    private final OutboxWriter outbox;

    public AuditedProductAdmin(CreateProductUseCase create, UpdateProductUseCase update, PublishProductUseCase publish,
                               ArchiveProductUseCase archive, AddImageUseCase addImage, RemoveImageUseCase removeImage,
                               ChangePrimaryImageUseCase changePrimary, ProductAttributesUseCase attributes,
                               GetProductUseCase get, ProductAuditLog audit, ProductGroupingRepository grouping,
                               TransactionalOperator tx, Clock clock, OutboxWriter outbox) {
        this.create = create;
        this.update = update;
        this.publish = publish;
        this.archive = archive;
        this.addImage = addImage;
        this.removeImage = removeImage;
        this.changePrimary = changePrimary;
        this.attributes = attributes;
        this.get = get;
        this.audit = audit;
        this.grouping = grouping;
        this.tx = tx;
        this.clock = clock;
        this.outbox = outbox;
    }

    public Mono<ProductResult> create(UUID actor, CreateProductCommand command) {
        return tx.transactional(create.execute(command)
            .flatMap(created -> record(actor, created.id(), Action.CREATED, ProductAuditDiff.between(null, created)).thenReturn(created)));
    }

    /** The wizard's first save: a DRAFT nobody but staff can see. */
    public Mono<ProductResult> createDraft(UUID actor, CreateProductCommand command) {
        return tx.transactional(create.executeDraft(command)
            .flatMap(created -> record(actor, created.id(), Action.CREATED, ProductAuditDiff.between(null, created)).thenReturn(created)));
    }

    public Mono<ProductResult> update(UUID actor, UpdateProductCommand command) {
        return changing(actor, command.productId(), Action.UPDATED, () -> update.execute(command));
    }

    public Mono<ProductResult> publish(UUID actor, ProductId id) {
        return changing(actor, id, Action.PUBLISHED, () -> publish.execute(id));
    }

    public Mono<ProductResult> archive(UUID actor, ProductId id) {
        return changing(actor, id, Action.ARCHIVED, () -> archive.execute(new ArchiveProductCommand(id)));
    }

    public Mono<ProductResult> addImage(UUID actor, AddProductImageCommand command) {
        return changing(actor, command.productId(), Action.IMAGE_ADDED, () -> addImage.execute(command));
    }

    public Mono<ProductResult> removeImage(UUID actor, RemoveProductImageCommand command) {
        return changing(actor, command.productId(), Action.IMAGE_REMOVED, () -> removeImage.execute(command));
    }

    public Mono<ProductResult> changePrimaryImage(UUID actor, ChangePrimaryImageCommand command) {
        return changing(actor, command.productId(), Action.PRIMARY_IMAGE_CHANGED, () -> changePrimary.execute(command));
    }

    public Mono<Map<String, String>> replaceAttributes(UUID actor, ProductId id, Map<String, String> next) {
        return tx.transactional(attributes.get(id).flatMap(before ->
            attributes.replace(id, next).flatMap(after -> {
                var changes = attributeChanges(before, after);
                return (changes.isEmpty() ? Mono.<Void>empty() : record(actor, id.value(), Action.ATTRIBUTES_CHANGED, changes)).thenReturn(after);
            })));
    }

    /** Puts a product in a family (a new one of its own when {@code familyId} is null) with a short label such as "Size 5" or "Blue". */
    public Mono<Variant> setVariant(UUID actor, UUID productId, UUID familyId, String label) {
        var cleaned = label == null || label.isBlank() ? null : label.trim();
        if (cleaned != null && cleaned.length() > 40) {
            return Mono.error(new CatalogDomainException(CatalogErrorCode.VALIDATION_ERROR, "A variant label can have at most 40 characters"));
        }
        var variant = new Variant(productId, familyId == null ? UUID.randomUUID() : familyId, cleaned);
        return tx.transactional(grouping.findVariant(productId).map(Optional::of).defaultIfEmpty(Optional.empty()).flatMap(before ->
            grouping.saveVariant(variant)
                .then(record(actor, productId, Action.VARIANT_SET, Map.of(
                    "variantLabel", new Change(before.map(Variant::label).orElse(null), cleaned),
                    "family", new Change(before.map(v -> v.familyId().toString()).orElse(null), variant.familyId().toString()))))
                .thenReturn(variant)));
    }

    public Mono<ProductResult> find(UUID productId) {
        return get.execute(ProductId.fromUUID(productId));
    }

    public Mono<Variant> variantOf(UUID productId) {
        return grouping.findVariant(productId);
    }

    /** All variants of the same item, the product itself included. */
    public reactor.core.publisher.Flux<Variant> family(UUID productId) {
        return grouping.familyOf(productId);
    }

    public Mono<List<String>> tags(UUID productId) {
        return grouping.tags(productId);
    }

    /** Replaces the search tags: lower case, trimmed, no duplicates, at most 15 of 2-40 letters, digits, spaces or hyphens. */
    public Mono<List<String>> replaceTags(UUID actor, UUID productId, List<String> requested) {
        return Mono.defer(() -> {
            var tags = normaliseTags(requested);
            return tx.transactional(get.execute(ProductId.fromUUID(productId)).then(grouping.tags(productId)).flatMap(before -> {
                if (before.equals(tags)) {
                    return Mono.just(tags);
                }
                return grouping.replaceTags(productId, tags)
                    .then(record(actor, productId, Action.TAGS_CHANGED, Map.of("tags", new Change(String.join(", ", before), String.join(", ", tags)))))
                    .thenReturn(tags);
            }));
        });
    }

    static List<String> normaliseTags(List<String> requested) {
        var seen = new TreeSet<String>();
        for (var raw : requested == null ? List.<String>of() : requested) {
            var tag = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
            if (tag.isEmpty()) {
                continue;
            }
            if (!tag.matches("[a-z0-9][a-z0-9 -]{1,39}")) {
                throw new CatalogDomainException(CatalogErrorCode.VALIDATION_ERROR, "Tags use 2-40 letters, digits, spaces or hyphens: '" + raw + "'");
            }
            seen.add(tag);
        }
        if (seen.size() > 15) {
            throw new CatalogDomainException(CatalogErrorCode.VALIDATION_ERROR, "A product can have at most 15 tags");
        }
        return new ArrayList<>(seen);
    }

    /** History of one product, most recent first. */
    public Flux<ProductAuditEntry> history(UUID productId, int limit) {
        return audit.forProduct(productId, limit);
    }

    /** Records an action decided elsewhere (the wizard's price and starting stock) with the same actor and clock. */
    public Mono<Void> record(UUID actor, UUID productId, Action action, Map<String, Change> changes) {
        var now = clock.instant();
        var recorded = audit.record(ProductAuditEntry.of(productId, actor, action, changes, now));
        return REINDEXING.contains(action)
            ? recorded.then(outbox.enqueue(OutboxMessage.of(OutboxMessageTypes.REINDEX_PRODUCT, productId + "@" + now.toEpochMilli(), Map.of("productId", productId.toString()))))
            : recorded;
    }

    /** Changes that alter what the AI knows about a product (its words, its attributes, or whether it is published): the AI index is told in the same transaction. */
    private static final java.util.Set<Action> REINDEXING = java.util.EnumSet.of(Action.PUBLISHED, Action.UPDATED, Action.ARCHIVED, Action.ATTRIBUTES_CHANGED);

    private Mono<ProductResult> changing(UUID actor, ProductId id, Action action, java.util.function.Supplier<Mono<ProductResult>> change) {
        Function<ProductResult, Mono<ProductResult>> run = before -> change.get().flatMap(after -> {
            var changes = ProductAuditDiff.between(before, after);
            return (changes.isEmpty() ? Mono.<Void>empty() : record(actor, id.value(), action, changes)).thenReturn(after);
        });
        return tx.transactional(get.execute(id).flatMap(run));
    }

    private static Map<String, Change> attributeChanges(Map<String, String> before, Map<String, String> after) {
        var changes = new TreeMap<String, Change>();
        var keys = new TreeMap<String, Boolean>();
        before.keySet().forEach(k -> keys.put(k, true));
        after.keySet().forEach(k -> keys.put(k, true));
        keys.keySet().forEach(k -> {
            var b = before.get(k);
            var a = after.get(k);
            if (b == null ? a != null : !b.equals(a)) {
                changes.put(k, new Change(b, a));
            }
        });
        return changes;
    }
}
