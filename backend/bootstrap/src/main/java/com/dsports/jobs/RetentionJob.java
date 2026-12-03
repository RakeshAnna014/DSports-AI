package com.dsports.jobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Deletes technical rows that have no business value once they are old: idle rate-limit counters and delivered outbox events.
 * Business records (orders, payments, bookings, cases, matches) are never touched here: how long those are kept is a business and legal
 * decision that has not been made (docs/runbook/launch-readiness.md lists it as open). Expired refresh tokens are cleaned by their own job.
 */
@Component
public class RetentionJob {

    private static final Logger log = LoggerFactory.getLogger(RetentionJob.class);

    private final DatabaseClient db;
    private final Duration rateLimitIdle;
    private final Duration outboxDone;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public RetentionJob(DatabaseClient db,
                        @Value("${app.retention.rate-limit-idle:P1D}") Duration rateLimitIdle,
                        @Value("${app.retention.outbox-done:P30D}") Duration outboxDone) {
        this.db = db;
        this.rateLimitIdle = rateLimitIdle;
        this.outboxDone = outboxDone;
    }

    @Scheduled(cron = "${app.retention.cron:0 30 3 * * ?}")
    public void run() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        purge("DELETE FROM rate_limit_counters WHERE window_start < now() - make_interval(secs => :secs)", rateLimitIdle)
            .doOnNext(n -> log.info("Retention: removed {} idle rate-limit counter(s)", n))
            .then(purge("DELETE FROM outbox_events WHERE status = 'DONE' AND processed_at < now() - make_interval(secs => :secs)", outboxDone)
                .doOnNext(n -> log.info("Retention: removed {} delivered outbox event(s)", n)))
            .doFinally(signal -> running.set(false))
            .subscribe(n -> { }, e -> log.error("Retention run failed: {}", e.toString(), e));
    }

    private reactor.core.publisher.Mono<Long> purge(String sql, Duration age) {
        return db.sql(sql).bind("secs", (double) age.toSeconds()).fetch().rowsUpdated();
    }
}
