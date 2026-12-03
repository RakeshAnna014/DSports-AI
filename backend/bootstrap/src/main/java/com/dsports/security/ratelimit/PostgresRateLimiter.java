package com.dsports.security.ratelimit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.r2dbc.core.DatabaseClient;
import reactor.core.publisher.Mono;

import java.time.Duration;

/**
 * Fixed-window limiter whose counters live in Postgres, so several replicas share one limit. A single atomic upsert counts the request and
 * restarts an expired window in the same statement; the database clock is used so replicas with skewed clocks agree.
 * If the database cannot be reached the request is decided by the per-instance fallback (availability over strictness) and the failure is logged.
 */
public final class PostgresRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(PostgresRateLimiter.class);

    private static final String COUNT = """
        INSERT INTO rate_limit_counters (key, window_start, hits) VALUES (:key, now(), 1)
        ON CONFLICT (key) DO UPDATE SET
            window_start = CASE WHEN rate_limit_counters.window_start <= now() - make_interval(secs => :span) THEN now() ELSE rate_limit_counters.window_start END,
            hits         = CASE WHEN rate_limit_counters.window_start <= now() - make_interval(secs => :span) THEN 1 ELSE rate_limit_counters.hits + 1 END
        RETURNING hits, CEIL(EXTRACT(EPOCH FROM (window_start + make_interval(secs => :span) - now())))::bigint AS retry
        """;

    private final DatabaseClient db;
    private final RateLimiter fallback;

    public PostgresRateLimiter(DatabaseClient db, RateLimiter fallback) {
        this.db = db;
        this.fallback = fallback;
    }

    @Override
    public Mono<Decision> tryAcquire(String key, int limit, Duration window) {
        if (limit <= 0) {
            return Mono.just(new Decision(false, 1));
        }
        return Mono.defer(() -> db.sql(COUNT).bind("key", key.length() > 200 ? key.substring(0, 200) : key).bind("span", (double) window.toSeconds())
            .map((row, meta) -> {
                int hits = row.get("hits", Integer.class);
                long retry = Math.max(1, row.get("retry", Long.class));
                return hits <= limit ? new Decision(true, 0) : new Decision(false, retry);
            })
            .one())
            .onErrorResume(e -> {
                log.error("Shared rate limiter unavailable, using this instance's own counter: {}", e.toString());
                return fallback.tryAcquire(key, limit, window);
            });
    }
}
