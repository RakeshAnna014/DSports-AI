package com.dsports.catalog.domain.model;

import com.dsports.catalog.domain.event.ProductArchivedEvent;
import com.dsports.catalog.domain.event.ProductPublishedEvent;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DRAFT -> ACTIVE (published) -> ARCHIVED. A draft is never visible; an archived product is final. */
class ProductLifecycleTest {

    private static Product draft() {
        return Product.createDraft(SKU.from("BAT-900"), ProductName.from("Willow Bat"), Slug.from("willow-bat"), ProductDescription.from("A bat"),
            BrandId.generate(), CategoryId.generate(), SportId.generate(), null, null);
    }

    @Test
    void aNewDraftIsNotPublished() {
        var product = draft();
        assertThat(product.getStatus()).isEqualTo(Status.DRAFT);
        assertThat(product.getStatus().isActive()).as("only ACTIVE (published) is visible to customers").isFalse();
        assertThat(product.getStatus().isDraft()).isTrue();
    }

    @Test
    void theOldCreateStillPublishesImmediately() {
        var product = Product.create(SKU.from("BAT-901"), ProductName.from("Old Way"), Slug.from("old-way"), null, BrandId.generate(), CategoryId.generate(), SportId.generate(), null, null);
        assertThat(product.getStatus()).isEqualTo(Status.ACTIVE);
    }

    @Test
    void publishingADraftMakesItActiveAndRecordsOneEvent() {
        var product = draft();
        product.clearDomainEvents();

        product.publish();

        assertThat(product.getStatus()).isEqualTo(Status.ACTIVE);
        assertThat(product.getDomainEvents()).singleElement().isInstanceOf(ProductPublishedEvent.class);
    }

    @Test
    void aPublishedProductCannotBePublishedAgain() {
        var product = draft();
        product.publish();
        assertThatThrownBy(product::publish).isInstanceOf(IllegalStateException.class).hasMessageContaining("already published");
    }

    @Test
    void aDraftCanBeEditedAndArchivedWithoutEverBeingPublished() {
        var product = draft();
        product.update(SKU.from("BAT-900"), ProductName.from("Better Name"), Slug.from("better-name"), null, product.getBrandId(), product.getCategoryId(), product.getSportId(), null, null);
        assertThat(product.getStatus()).isEqualTo(Status.DRAFT);

        product.clearDomainEvents();
        product.archive();

        assertThat(product.getStatus()).isEqualTo(Status.ARCHIVED);
        assertThat(product.getDomainEvents()).singleElement().isInstanceOf(ProductArchivedEvent.class);
    }

    @Test
    void anArchivedProductIsFinal() {
        var product = draft();
        product.archive();
        assertThatThrownBy(product::publish).isInstanceOf(IllegalStateException.class).hasMessageContaining("archived");
        assertThatThrownBy(product::archive).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> product.update(SKU.from("X-1"), ProductName.from("N"), Slug.from("n"), null, product.getBrandId(), product.getCategoryId(), product.getSportId(), null, null))
            .isInstanceOf(IllegalStateException.class);
    }
}
