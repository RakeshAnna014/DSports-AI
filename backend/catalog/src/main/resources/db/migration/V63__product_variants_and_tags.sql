-- A product family groups sellable variants (size / weight / colour) of the same item; photos belong to the family.
-- Every product is in exactly one family (its own, when it has no siblings) and has an optional short variant label.
CREATE TABLE product_variants (
    product_id     UUID PRIMARY KEY,
    family_id      UUID        NOT NULL,
    variant_label  VARCHAR(40),
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);
CREATE INDEX ix_product_variants_family ON product_variants (family_id);

-- Free-form search tags written by staff (lower case, one row per tag).
CREATE TABLE product_tags (
    product_id  UUID        NOT NULL,
    tag         VARCHAR(40) NOT NULL,
    PRIMARY KEY (product_id, tag)
);
CREATE INDEX ix_product_tags_tag ON product_tags (tag);
