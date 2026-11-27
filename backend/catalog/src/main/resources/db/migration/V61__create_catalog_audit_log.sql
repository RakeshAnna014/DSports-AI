-- Append-only audit of product changes made by staff (who, what, before -> after, when).
-- No foreign keys on purpose: the record must outlive the product and the person it describes.
-- "changes" is a JSON object {"field": {"before": "...", "after": "..."}}; values are text so every field reads the same way.
CREATE TABLE catalog_audit_log (
    id           UUID PRIMARY KEY,
    product_id   UUID        NOT NULL,
    actor_id     UUID        NOT NULL,
    action       VARCHAR(30) NOT NULL,
    changes      TEXT        NOT NULL DEFAULT '{}',
    occurred_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE INDEX ix_catalog_audit_product_time ON catalog_audit_log (product_id, occurred_at DESC);
CREATE INDEX ix_catalog_audit_time ON catalog_audit_log (occurred_at DESC);
