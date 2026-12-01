package com.dsports.catalog.media;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.stream.Stream;

/** Development storage: a folder on disk. Blocking file calls run on the elastic scheduler, never on the event loop. */
public class LocalDiskMediaStorage implements MediaStorage {

    private final Path root;

    public LocalDiskMediaStorage(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    private Path resolve(String key) {
        var path = root.resolve(MediaStorage.requireValid(key)).normalize();
        if (!path.startsWith(root)) {
            throw new IllegalArgumentException("Invalid media key");
        }
        return path;
    }

    @Override
    public Mono<Void> put(String key, byte[] content, String contentType) {
        return Mono.<Void>fromRunnable(() -> {
            try {
                var target = resolve(key);
                Files.createDirectories(target.getParent());
                var temp = Files.createTempFile(target.getParent(), ".upload-", ".tmp");
                Files.write(temp, content);
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<byte[]> get(String key) {
        return Mono.fromCallable(() -> {
            try {
                return Files.readAllBytes(resolve(key));
            } catch (NoSuchFileException e) {
                return null;
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<Void> delete(String key) {
        return Mono.<Void>fromRunnable(() -> {
            try {
                Files.deleteIfExists(resolve(key));
                var parent = resolve(key).getParent();
                if (Files.isDirectory(parent)) {
                    try (Stream<Path> left = Files.list(parent)) {
                        if (left.findAny().isEmpty()) {
                            Files.deleteIfExists(parent);
                        }
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Flux<Entry> list() {
        return Flux.<Entry>defer(() -> {
            if (!Files.isDirectory(root)) {
                return Flux.empty();
            }
            try (Stream<Path> walk = Files.walk(root, 2)) {
                return Flux.fromIterable(walk.filter(Files::isRegularFile).map(p -> {
                    var key = root.relativize(p).toString().replace('\\', '/');
                    try {
                        return new Entry(key, Files.getLastModifiedTime(p).toInstant());
                    } catch (IOException e) {
                        return new Entry(key, Instant.now());
                    }
                }).filter(e -> MediaStorage.isValidKey(e.key())).toList());
            } catch (IOException e) {
                return Flux.error(new UncheckedIOException(e));
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }
}
