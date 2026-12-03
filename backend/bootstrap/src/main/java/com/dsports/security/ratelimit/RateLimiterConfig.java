package com.dsports.security.ratelimit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.r2dbc.core.DatabaseClient;

import java.time.Clock;

/** Chooses where request counts live: {@code memory} (default, one instance) or {@code postgres} (shared by all replicas). Any other value fails start-up. */
@Configuration
public class RateLimiterConfig {

    @Bean
    RateLimiter rateLimiter(Clock clock, DatabaseClient db, @Value("${app.rate-limit.store:memory}") String store) {
        var local = new FixedWindowRateLimiter(clock);
        return switch (store) {
            case "memory" -> local;
            case "postgres" -> new PostgresRateLimiter(db, local);
            default -> throw new IllegalStateException("app.rate-limit.store must be memory or postgres, got '" + store + "'");
        };
    }
}
