package com.dsports.catalog.media;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Removes stored pictures that no photo record points to (an upload that stopped half-way, or a delete whose file removal failed).
 * Files younger than the grace period are left alone so a picture being uploaded right now is never taken away.
 */
public class OrphanMediaCleaner {

    private static final Logger log = LoggerFactory.getLogger(OrphanMediaCleaner.class);

    private final MediaStorage storage;
    private final ProductMediaRepository media;
    private final Clock clock;
    private final Duration grace;

    public OrphanMediaCleaner(MediaStorage storage, ProductMediaRepository media, Clock clock, Duration grace) {
        this.storage = storage;
        this.media = media;
        this.clock = clock;
        this.grace = grace;
    }

    /** @return how many stored files were removed */
    public Mono<Long> cleanOnce() {
        var cutoff = clock.instant().minus(grace);
        return storage.list().filter(e -> e.lastModified().isBefore(cutoff)).collectList().flatMap(old -> {
            var ids = old.stream().map(e -> UUID.fromString(e.key().substring(0, 36))).distinct().toList();
            return media.existing(ids).flatMap(known -> {
                List<String> orphans = old.stream().filter(e -> !known.contains(UUID.fromString(e.key().substring(0, 36)))).map(MediaStorage.Entry::key).toList();
                return reactor.core.publisher.Flux.fromIterable(orphans).concatMap(key -> storage.delete(key).thenReturn(1L)).count()
                    .doOnNext(n -> {
                        if (n > 0) {
                            log.info("Removed {} orphaned photo file(s)", n);
                        }
                    });
            });
        });
    }
}
