package com.dsports.catalog.domain.model;

/**
 * A product's life: DRAFT (being prepared by staff, invisible to customers and the assistant) -> ACTIVE (published: in the shop and searchable) -> ARCHIVED (gone from the shop and the
 * assistant; final). ACTIVE is the stored name of "published" so every existing product and every reader of the status keeps working.
 */
public enum Status {
    DRAFT,
    ACTIVE,
    ARCHIVED;

    public boolean isDraft() {
        return this == DRAFT;
    }

    public boolean isActive() {
        return this == ACTIVE;
    }

    public boolean isArchived() {
        return this == ARCHIVED;
    }

    public Status transitionTo(Status target) {
        if (this == ARCHIVED) {
            throw new IllegalStateException("Cannot transition from ARCHIVED status");
        }
        return target;
    }
}
