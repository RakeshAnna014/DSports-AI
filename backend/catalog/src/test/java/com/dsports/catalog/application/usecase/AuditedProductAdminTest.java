package com.dsports.catalog.application.usecase;

import com.dsports.catalog.application.command.CreateProductCommand;
import com.dsports.catalog.application.port.ProductAuditLog;
import com.dsports.catalog.application.result.ProductAuditEntry;
import com.dsports.catalog.application.result.ProductAuditEntry.Action;
import com.dsports.catalog.application.result.ProductImageResult;
import com.dsports.catalog.application.result.ProductResult;
import com.dsports.catalog.domain.model.ProductId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Every product change a staff member makes is recorded: who, what, before and after, when. */
class AuditedProductAdminTest {

    private static final UUID ACTOR = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-11-27T09:00:00Z");

    private final CreateProductUseCase create = mock(CreateProductUseCase.class);
    private final UpdateProductUseCase update = mock(UpdateProductUseCase.class);
    private final PublishProductUseCase publish = mock(PublishProductUseCase.class);
    private final ArchiveProductUseCase archive = mock(ArchiveProductUseCase.class);
    private final ProductAttributesUseCase attributes = mock(ProductAttributesUseCase.class);
    private final GetProductUseCase get = mock(GetProductUseCase.class);
    private final ProductAuditLog audit = mock(ProductAuditLog.class);
    private final com.dsports.catalog.application.port.ProductGroupingRepository grouping = mock(com.dsports.catalog.application.port.ProductGroupingRepository.class);
    private final TransactionalOperator tx = mock(TransactionalOperator.class);
    private final com.dsports.shared.application.outbox.OutboxWriter outbox = mock(com.dsports.shared.application.outbox.OutboxWriter.class);
    private AuditedProductAdmin admin;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(tx.transactional(any(Mono.class))).thenAnswer(call -> call.getArgument(0));
        when(audit.record(any())).thenReturn(Mono.empty());
        when(outbox.enqueue(any())).thenReturn(Mono.empty());
        admin = new AuditedProductAdmin(create, update, publish, archive, mock(AddImageUseCase.class), mock(RemoveImageUseCase.class),
            mock(ChangePrimaryImageUseCase.class), attributes, get, audit, grouping, tx, Clock.fixed(NOW, ZoneOffset.UTC), outbox);
    }

    private static ProductResult product(UUID id, String name, String status) {
        return new ProductResult(id, "BAT-1", name, "willow-bat", "Good bat", UUID.fromString("00000000-0000-0000-0000-000000000001"),
            UUID.fromString("00000000-0000-0000-0000-000000000002"), UUID.fromString("00000000-0000-0000-0000-000000000003"),
            null, null, null, null, null, null, status, List.of(new ProductImageResult(UUID.randomUUID(), "/img/a.jpg", 0, true)), NOW, NOW);
    }

    private ProductAuditEntry recorded() {
        var captor = ArgumentCaptor.forClass(ProductAuditEntry.class);
        verify(audit).record(captor.capture());
        return captor.getValue();
    }

    @Test
    void creatingAProductRecordsWhoCreatedItAndWhatItStartedAs() {
        var id = UUID.randomUUID();
        when(create.execute(any())).thenReturn(Mono.just(product(id, "Willow Bat", "DRAFT")));

        StepVerifier.create(admin.create(ACTOR, mock(CreateProductCommand.class))).expectNextCount(1).verifyComplete();

        var entry = recorded();
        assertThat(entry.actorId()).isEqualTo(ACTOR);
        assertThat(entry.productId()).isEqualTo(id);
        assertThat(entry.action()).isEqualTo(Action.CREATED);
        assertThat(entry.occurredAt()).isEqualTo(NOW);
        assertThat(entry.changes().get("name").before()).isNull();
        assertThat(entry.changes().get("name").after()).isEqualTo("Willow Bat");
        assertThat(entry.changes().get("status").after()).isEqualTo("DRAFT");
    }

    @Test
    void editingRecordsOnlyTheFieldsThatChangedWithBeforeAndAfter() {
        var id = UUID.randomUUID();
        when(get.execute(any())).thenReturn(Mono.just(product(id, "Willow Bat", "ACTIVE")));
        when(update.execute(any())).thenReturn(Mono.just(product(id, "Willow Bat Pro", "ACTIVE")));

        StepVerifier.create(admin.update(ACTOR, new com.dsports.catalog.application.command.UpdateProductCommand(
            ProductId.fromUUID(id), "BAT-1", "Willow Bat Pro", "willow-bat", "Good bat", null, null, null, null, null, null, null, null, null)))
            .expectNextCount(1).verifyComplete();

        var entry = recorded();
        assertThat(entry.action()).isEqualTo(Action.UPDATED);
        assertThat(entry.changes()).containsOnlyKeys("name");
        assertThat(entry.changes().get("name").before()).isEqualTo("Willow Bat");
        assertThat(entry.changes().get("name").after()).isEqualTo("Willow Bat Pro");
    }

    @Test
    void anEditThatChangesNothingRecordsNothing() {
        var id = UUID.randomUUID();
        when(get.execute(any())).thenReturn(Mono.just(product(id, "Willow Bat", "ACTIVE")));
        when(update.execute(any())).thenReturn(Mono.just(product(id, "Willow Bat", "ACTIVE")));

        StepVerifier.create(admin.update(ACTOR, new com.dsports.catalog.application.command.UpdateProductCommand(
            ProductId.fromUUID(id), "BAT-1", "Willow Bat", "willow-bat", "Good bat", null, null, null, null, null, null, null, null, null)))
            .expectNextCount(1).verifyComplete();

        verify(audit, never()).record(any());
    }

    @Test
    void publishingAndArchivingAreRecordedAsStatusChanges() {
        var id = UUID.randomUUID();
        when(get.execute(any())).thenReturn(Mono.just(product(id, "Willow Bat", "DRAFT")));
        when(publish.execute(any())).thenReturn(Mono.just(product(id, "Willow Bat", "ACTIVE")));

        StepVerifier.create(admin.publish(ACTOR, ProductId.fromUUID(id))).expectNextCount(1).verifyComplete();

        var entry = recorded();
        assertThat(entry.action()).isEqualTo(Action.PUBLISHED);
        assertThat(entry.changes().get("status").before()).isEqualTo("DRAFT");
        assertThat(entry.changes().get("status").after()).isEqualTo("ACTIVE");
    }

    @Test
    void ifTheAuditRecordCannotBeSavedTheWholeChangeFails() {
        var id = UUID.randomUUID();
        when(get.execute(any())).thenReturn(Mono.just(product(id, "Willow Bat", "ACTIVE")));
        when(archive.execute(any())).thenReturn(Mono.just(product(id, "Willow Bat", "ARCHIVED")));
        when(audit.record(any())).thenReturn(Mono.error(new IllegalStateException("audit store down")));

        StepVerifier.create(admin.archive(ACTOR, ProductId.fromUUID(id)))
            .expectErrorMessage("audit store down").verify();
    }

    @Test
    void tagsAreCleanedAndTheChangeIsRecorded() {
        var id = UUID.randomUUID();
        when(get.execute(any())).thenReturn(Mono.just(product(id, "Willow Bat", "DRAFT")));
        when(grouping.tags(id)).thenReturn(Mono.just(List.of("junior")));
        when(grouping.replaceTags(any(), any())).thenReturn(Mono.empty());

        StepVerifier.create(admin.replaceTags(ACTOR, id, List.of("  Cricket Bat ", "cricket bat", "Willow", "")))
            .expectNext(List.of("cricket bat", "willow")).verifyComplete();

        var entry = recorded();
        assertThat(entry.action()).isEqualTo(Action.TAGS_CHANGED);
        assertThat(entry.changes().get("tags").before()).isEqualTo("junior");
        assertThat(entry.changes().get("tags").after()).isEqualTo("cricket bat, willow");
    }

    @Test
    void badTagsAreRefused() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> AuditedProductAdmin.normaliseTags(List.of("<script>")))
            .hasMessageContaining("Tags use 2-40");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> AuditedProductAdmin.normaliseTags(java.util.stream.IntStream.range(0, 16).mapToObj(i -> "tag" + i).toList()))
            .hasMessageContaining("at most 15");
    }

    @Test
    void changingAttributesRecordsEachKeyThatChanged() {
        var id = ProductId.generate();
        when(attributes.get(id)).thenReturn(Mono.just(Map.of("material", "Willow", "skillLevel", "Beginner")));
        when(attributes.replace(any(), any())).thenReturn(Mono.just(Map.of("material", "Kashmir willow", "skillLevel", "Beginner", "grade", "A")));

        StepVerifier.create(admin.replaceAttributes(ACTOR, id, Map.of())).expectNextCount(1).verifyComplete();

        var entry = recorded();
        assertThat(entry.action()).isEqualTo(Action.ATTRIBUTES_CHANGED);
        assertThat(entry.changes()).containsOnlyKeys("material", "grade");
        assertThat(entry.changes().get("grade").before()).isNull();
    }

    private com.dsports.shared.application.outbox.OutboxMessage enqueued() {
        var captor = ArgumentCaptor.forClass(com.dsports.shared.application.outbox.OutboxMessage.class);
        verify(outbox).enqueue(captor.capture());
        return captor.getValue();
    }

    @Test
    void publishingEditingAndArchivingTellTheAiIndexInTheSameTransaction() {
        var id = UUID.randomUUID();
        when(get.execute(any())).thenReturn(Mono.just(product(id, "Willow Bat", "DRAFT")));
        when(publish.execute(any())).thenReturn(Mono.just(product(id, "Willow Bat", "ACTIVE")));

        StepVerifier.create(admin.publish(ACTOR, ProductId.fromUUID(id))).expectNextCount(1).verifyComplete();

        var message = enqueued();
        assertThat(message.type()).isEqualTo(com.dsports.shared.application.outbox.OutboxMessageTypes.REINDEX_PRODUCT);
        assertThat(message.aggregateId()).isEqualTo(id + "@" + NOW.toEpochMilli());
        assertThat(message.payload()).containsEntry("productId", id.toString());
    }

    @Test
    void archivingTellsTheAiIndexToo() {
        var id = UUID.randomUUID();
        when(get.execute(any())).thenReturn(Mono.just(product(id, "Willow Bat", "ACTIVE")));
        when(archive.execute(any())).thenReturn(Mono.just(product(id, "Willow Bat", "ARCHIVED")));

        StepVerifier.create(admin.archive(ACTOR, ProductId.fromUUID(id))).expectNextCount(1).verifyComplete();

        assertThat(enqueued().payload()).containsEntry("productId", id.toString());
    }

    @Test
    void changesTheAiNeverSeesDoNotCreateIndexWork() {
        var id = UUID.randomUUID();
        when(create.execute(any())).thenReturn(Mono.just(product(id, "Willow Bat", "DRAFT")));

        StepVerifier.create(admin.create(ACTOR, mock(CreateProductCommand.class))).expectNextCount(1).verifyComplete();
        StepVerifier.create(admin.record(ACTOR, id, Action.PRICE_CHANGED, Map.of())).verifyComplete();
        StepVerifier.create(admin.record(ACTOR, id, Action.IMAGE_ADDED, Map.of())).verifyComplete();

        verify(outbox, never()).enqueue(any());
    }

    @Test
    void ifTheIndexMessageCannotBeSavedTheChangeFailsToo() {
        var id = UUID.randomUUID();
        when(get.execute(any())).thenReturn(Mono.just(product(id, "Willow Bat", "DRAFT")));
        when(publish.execute(any())).thenReturn(Mono.just(product(id, "Willow Bat", "ACTIVE")));
        when(outbox.enqueue(any())).thenReturn(Mono.error(new IllegalStateException("outbox down")));

        StepVerifier.create(admin.publish(ACTOR, ProductId.fromUUID(id))).expectError(IllegalStateException.class).verify();
    }
}
