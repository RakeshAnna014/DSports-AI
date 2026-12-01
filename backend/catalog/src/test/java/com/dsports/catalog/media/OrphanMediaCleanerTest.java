package com.dsports.catalog.media;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import reactor.core.publisher.Mono;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.nio.file.attribute.FileTime;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;

class OrphanMediaCleanerTest {

    @Test
    void removesOnlyOldFilesWithoutARecord(@TempDir Path dir) throws Exception {
        var storage = new LocalDiskMediaStorage(dir);
        var now = Instant.parse("2026-06-01T12:00:00Z");
        var clock = Clock.fixed(now, ZoneOffset.UTC);
        var registered = UUID.randomUUID();
        var oldOrphan = UUID.randomUUID();
        var freshOrphan = UUID.randomUUID();
        for (var id : new UUID[]{registered, oldOrphan, freshOrphan}) {
            storage.put(id + "/full.jpg", new byte[]{1}, "image/jpeg").block();
            storage.put(id + "/card.jpg", new byte[]{1}, "image/jpeg").block();
        }
        for (var id : new UUID[]{registered, oldOrphan}) {
            for (var size : new String[]{"full", "card"}) {
                Files.setLastModifiedTime(dir.resolve(id + "/" + size + ".jpg"), FileTime.from(now.minus(Duration.ofHours(5))));
            }
        }
        for (var size : new String[]{"full", "card"}) {
            Files.setLastModifiedTime(dir.resolve(freshOrphan + "/" + size + ".jpg"), FileTime.from(now.minus(Duration.ofMinutes(5))));
        }
        var repository = Mockito.mock(ProductMediaRepository.class);
        Mockito.when(repository.existing(anyCollection())).thenReturn(Mono.just(Set.of(registered)));

        var removed = new OrphanMediaCleaner(storage, repository, clock, Duration.ofHours(1)).cleanOnce().block();

        assertThat(removed).isEqualTo(2L);
        assertThat(storage.get(oldOrphan + "/full.jpg").block()).isNull();
        assertThat(storage.get(oldOrphan + "/card.jpg").block()).isNull();
        assertThat(storage.get(registered + "/full.jpg").block()).isNotNull();
        assertThat(storage.get(freshOrphan + "/full.jpg").block()).isNotNull(); // maybe still being uploaded
    }

    @Test
    void doesNothingWhenThereIsNothingStored(@TempDir Path dir) {
        var repository = Mockito.mock(ProductMediaRepository.class);
        Mockito.when(repository.existing(anyCollection())).thenReturn(Mono.just(Set.of()));
        var cleaner = new OrphanMediaCleaner(new LocalDiskMediaStorage(dir.resolve("none")), repository, Clock.systemUTC(), Duration.ofHours(1));
        assertThat(cleaner.cleanOnce().block()).isEqualTo(0L);
    }
}
