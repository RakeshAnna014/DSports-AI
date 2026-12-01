-- Photos uploaded by staff. The three processed sizes live in file storage under <id>/<size>.<ext>; this table is the register of what exists.
-- scope FAMILY: shown for the product and every other size/weight/colour in its family; scope VARIANT: shown only for product_id (an override).
CREATE TABLE product_media (
    id            UUID PRIMARY KEY,
    product_id    UUID         NOT NULL REFERENCES products (id),
    scope         VARCHAR(10)  NOT NULL CHECK (scope IN ('FAMILY', 'VARIANT')),
    content_type  VARCHAR(20)  NOT NULL CHECK (content_type IN ('image/jpeg', 'image/png')),
    width         INTEGER      NOT NULL,
    height        INTEGER      NOT NULL,
    size_bytes    INTEGER      NOT NULL,
    alt_text      VARCHAR(200),
    display_order INTEGER      NOT NULL DEFAULT 0,
    is_main       BOOLEAN      NOT NULL DEFAULT FALSE,
    created_by    UUID         NOT NULL,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);

CREATE INDEX ix_product_media_product ON product_media (product_id, display_order);
