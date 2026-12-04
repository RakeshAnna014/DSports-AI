-- Entries recorded in the same instant (a draft is created with its price, variant and stock in one go) had no defined order in the history.
-- A monotonic sequence is the tie-breaker: the history reads newest first by time, then by the order the rows were written.
ALTER TABLE catalog_audit_log ADD COLUMN seq BIGSERIAL;
CREATE INDEX ix_catalog_audit_product_seq ON catalog_audit_log (product_id, occurred_at DESC, seq DESC);
