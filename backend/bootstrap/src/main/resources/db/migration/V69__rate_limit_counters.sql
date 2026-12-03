-- Shared fixed-window counters so every backend replica enforces the same limit (app.rate-limit.store=postgres).
-- One row per limiter key; the window restarts in place, so the table never grows past the number of distinct keys seen
-- in the retention period (rows idle for a day are deleted by RateLimitCounterRetentionJob).
CREATE TABLE IF NOT EXISTS rate_limit_counters (
    key          VARCHAR(200) PRIMARY KEY,
    window_start TIMESTAMPTZ  NOT NULL,
    hits         INTEGER      NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_rate_limit_counters_window ON rate_limit_counters (window_start);
