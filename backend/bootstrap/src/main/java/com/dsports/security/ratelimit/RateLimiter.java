package com.dsports.security.ratelimit;

import reactor.core.publisher.Mono;

import java.time.Duration;

/** Counts one request per call and says whether it is allowed. Implementations: per-instance memory, or shared Postgres counters. */
public interface RateLimiter {

    record Decision(boolean allowed, long retryAfterSeconds) {}

    Mono<Decision> tryAcquire(String key, int limit, Duration window);
}
