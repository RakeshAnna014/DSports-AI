package com.dsports.catalog.application.usecase;

import com.dsports.catalog.application.command.AddProductImageCommand;
import com.dsports.catalog.application.command.ArchiveProductCommand;
import com.dsports.catalog.application.command.ChangePrimaryImageCommand;
import com.dsports.catalog.application.command.CreateProductCommand;
import com.dsports.catalog.application.command.RemoveProductImageCommand;
import com.dsports.catalog.application.command.UpdateProductCommand;
import com.dsports.catalog.application.port.ProductAuditLog;
import com.dsports.catalog.application.result.ProductAuditDiff;
import com.dsports.catalog.application.result.ProductAuditEntry;
import com.dsports.catalog.application.result.ProductAuditEntry.Action;
import com.dsports.catalog.application.result.ProductAuditEntry.Change;
import com.dsports.catalog.application.result.ProductResult;
import com.dsports.catalog.domain.model.ProductId;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.util.Map;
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
    private final TransactionalOperator tx;
    private final Clock clock;

    public AuditedProductAdmin(CreateProductUseCase create, UpdateProductUseCase update, PublishProductUseCase publish,
                               ArchiveProductUseCase archive, AddImageUseCase addImage, RemoveImageUseCase removeImage,
                               ChangePrimaryImageUseCase changePrimary, ProductAttributesUseCase attributes,
                               GetProductUseCase get, ProductAuditLog audit, TransactionalOperator tx, Clock clock) {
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
        this.tx = tx;
        this.clock = clock;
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

    /** History of one product, most recent first. */
    public Flux<ProductAuditEntry> history(UUID productId, int limit) {
        return audit.forProduct(productId, limit);
    }

    /** Records an action decided elsewhere (the wizard's price and starting stock) with the same actor and clock. */
    public Mono<Void> record(UUID actor, UUID productId, Action action, Map<String, Change> changes) {
        return audit.record(ProductAuditEntry.of(productId, actor, action, changes, clock.instant()));
    }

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
