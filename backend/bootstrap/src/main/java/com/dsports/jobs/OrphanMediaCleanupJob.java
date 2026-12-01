package com.dsports.jobs;

import com.dsports.catalog.media.OrphanMediaCleaner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

/** Periodically removes stored photo files that no photo record points to. */
@Component
public class OrphanMediaCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(OrphanMediaCleanupJob.class);

    private final OrphanMediaCleaner cleaner;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public OrphanMediaCleanupJob(OrphanMediaCleaner cleaner) {
        this.cleaner = cleaner;
    }

    @Scheduled(fixedDelayString = "${app.media.cleanup-interval:3600000}", initialDelayString = "${app.media.cleanup-initial-delay:300000}")
    public void run() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        cleaner.cleanOnce()
            .doFinally(signal -> running.set(false))
            .subscribe(removed -> { }, error -> log.error("Orphaned-photo cleanup failed: {}", error.toString()));
    }
}
