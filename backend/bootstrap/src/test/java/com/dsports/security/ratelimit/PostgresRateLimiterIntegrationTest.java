package com.dsports.security.ratelimit;

import com.dsports.DSportsApplication;
import com.dsports.jobs.RetentionJob;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The shared limiter on a real PostgreSQL with every migration: two limiter objects (two "replicas") over one database share one count, the window
 * restarts after it passes, an unreachable database falls back to the instance's own counter, and the retention job removes only idle counters.
 */
@Tag("integration")
@SpringBootTest(classes = DSportsApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "app.ground.expiry-initial-delay=PT24H", "app.orders.expiry-initial-delay=PT24H", "app.rate-limit.store=postgres"})
class PostgresRateLimiterIntegrationTest {

    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.r2dbc.url", () -> "r2dbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getFirstMappedPort() + "/" + POSTGRES.getDatabaseName());
        registry.add("spring.r2dbc.username", POSTGRES::getUsername);
        registry.add("spring.r2dbc.password", POSTGRES::getPassword);
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
    }

    @Autowired DatabaseClient db;
    @Autowired RateLimiter configured;
    @Autowired RetentionJob retention;

    private PostgresRateLimiter replica() {
        return new PostgresRateLimiter(db, new FixedWindowRateLimiter(Clock.systemUTC()));
    }

    @Test
    void the_application_uses_the_shared_limiter_when_asked() {
        assertThat(configured).isInstanceOf(PostgresRateLimiter.class);
    }

    @Test
    void two_replicas_share_one_limit_and_the_refusal_says_when_to_retry() {
        var a = replica();
        var b = replica();
        var key = "test:" + UUID.randomUUID();
        var window = Duration.ofMinutes(1);
        assertThat(a.tryAcquire(key, 3, window).block().allowed()).isTrue();
        assertThat(b.tryAcquire(key, 3, window).block().allowed()).isTrue();
        assertThat(a.tryAcquire(key, 3, window).block().allowed()).isTrue();
        var refused = b.tryAcquire(key, 3, window).block();
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.retryAfterSeconds()).isBetween(1L, 60L);
        assertThat(a.tryAcquire(key, 3, window).block().allowed()).isFalse();
        assertThat(a.tryAcquire("test:other-" + UUID.randomUUID(), 3, window).block().allowed()).isTrue();
    }

    @Test
    void a_window_that_has_passed_starts_again() {
        var key = "test:" + UUID.randomUUID();
        var limiter = replica();
        assertThat(limiter.tryAcquire(key, 1, Duration.ofSeconds(1)).block().allowed()).isTrue();
        assertThat(limiter.tryAcquire(key, 1, Duration.ofSeconds(1)).block().allowed()).isFalse();
        db.sql("UPDATE rate_limit_counters SET window_start = now() - interval '5 seconds' WHERE key = :k").bind("k", key).fetch().rowsUpdated().block();
        assertThat(limiter.tryAcquire(key, 1, Duration.ofSeconds(1)).block().allowed()).isTrue();
    }

    @Test
    void a_limit_of_zero_blocks_everything_and_an_overlong_key_is_accepted() {
        var limiter = replica();
        assertThat(limiter.tryAcquire("test:zero", 0, Duration.ofMinutes(1)).block().allowed()).isFalse();
        assertThat(limiter.tryAcquire("test:" + "x".repeat(500), 5, Duration.ofMinutes(1)).block().allowed()).isTrue();
    }

    @Test
    void an_unreachable_database_falls_back_to_the_instance_counter() {
        var failing = new PostgresRateLimiter(org.mockito.Mockito.mock(DatabaseClient.class, inv -> { throw new IllegalStateException("down"); }), new FixedWindowRateLimiter(Clock.systemUTC()));
        var key = "test:fallback-" + UUID.randomUUID();
        assertThat(failing.tryAcquire(key, 1, Duration.ofMinutes(1)).block().allowed()).isTrue();
        assertThat(failing.tryAcquire(key, 1, Duration.ofMinutes(1)).block().allowed()).isFalse();
    }

    @Test
    void retention_removes_idle_counters_and_keeps_live_ones() {
        var idle = "test:idle-" + UUID.randomUUID();
        var live = "test:live-" + UUID.randomUUID();
        replica().tryAcquire(idle, 5, Duration.ofMinutes(1)).block();
        replica().tryAcquire(live, 5, Duration.ofMinutes(1)).block();
        db.sql("UPDATE rate_limit_counters SET window_start = now() - interval '3 days' WHERE key = :k").bind("k", idle).fetch().rowsUpdated().block();
        retention.run();
        awaitCount(idle, 0);
        assertThat(count(live)).isEqualTo(1);
    }

    private long count(String key) {
        return db.sql("SELECT COUNT(*) AS n FROM rate_limit_counters WHERE key = :k").bind("k", key).map((r, m) -> r.get("n", Long.class)).one().block();
    }

    private void awaitCount(String key, long expected) {
        var deadline = System.currentTimeMillis() + 10_000;
        while (count(key) != expected && System.currentTimeMillis() < deadline) {
            try { Thread.sleep(100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
        assertThat(count(key)).isEqualTo(expected);
    }
}
