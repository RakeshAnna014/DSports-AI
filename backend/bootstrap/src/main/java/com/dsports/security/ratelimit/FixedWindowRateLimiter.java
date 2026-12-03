package com.dsports.security.ratelimit;

import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory fixed-window limiter (app.rate-limit.store=memory, the default). With several backend replicas each one counts separately, so the real
 * limit is (replicas x limit); use app.rate-limit.store=postgres (PostgresRateLimiter) when more than one instance runs. See docs/SECURITY.md.
 */
public final class FixedWindowRateLimiter implements RateLimiter {

    private record Window(long startMillis, int count) {}

    private static final int CLEANUP_THRESHOLD = 10_000;

    private final Clock clock;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    public FixedWindowRateLimiter(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Mono<Decision> tryAcquire(String key, int limit, Duration window) {
        return Mono.just(acquire(key, limit, window));
    }

    /** Counts one request for {@code key}; allowed while at most {@code limit} requests were seen in the current {@code window}. */
    Decision acquire(String key, int limit, Duration window) {
        long now = clock.millis();
        long span = window.toMillis();
        var result = new Decision[1];
        windows.compute(key, (k, current) -> {
            if (current == null || now - current.startMillis() >= span) {
                result[0] = new Decision(limit > 0, 0);
                return new Window(now, 1);
            }
            if (current.count() >= limit) {
                result[0] = new Decision(false, Math.max(1, (current.startMillis() + span - now + 999) / 1000));
                return current;
            }
            result[0] = new Decision(true, 0);
            return new Window(current.startMillis(), current.count() + 1);
        });
        if (windows.size() > CLEANUP_THRESHOLD) {
            windows.entrySet().removeIf(e -> now - e.getValue().startMillis() >= span);
        }
        return result[0];
    }

    int trackedKeys() {
        return windows.size();
    }
}
