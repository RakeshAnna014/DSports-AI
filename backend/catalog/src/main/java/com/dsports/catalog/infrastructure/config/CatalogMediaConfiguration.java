package com.dsports.catalog.infrastructure.config;

import com.dsports.catalog.application.usecase.AuditedProductAdmin;
import com.dsports.catalog.media.GcsMediaStorage;
import com.dsports.catalog.media.LocalDiskMediaStorage;
import com.dsports.catalog.media.MediaStorage;
import com.dsports.catalog.media.OrphanMediaCleaner;
import com.dsports.catalog.media.ProductMediaR2dbcAdapter;
import com.dsports.catalog.media.ProductMediaRepository;
import com.dsports.catalog.media.ProductMediaService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.web.reactive.function.client.WebClient;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;

/** Photo storage is chosen by {@code app.media.storage}: {@code local} (default, a folder) or {@code gcs} (a Google Cloud Storage bucket). */
@Configuration
public class CatalogMediaConfiguration {

    @Bean
    @ConditionalOnProperty(name = "app.media.storage", havingValue = "local", matchIfMissing = true)
    public MediaStorage localMediaStorage(@Value("${app.media.local-dir:./data/media}") String directory) {
        return new LocalDiskMediaStorage(Path.of(directory));
    }

    @Bean
    @ConditionalOnProperty(name = "app.media.storage", havingValue = "gcs")
    public MediaStorage gcsMediaStorage(WebClient.Builder builder,
                                        @Value("${app.media.gcs.bucket}") String bucket,
                                        @Value("${app.media.gcs.api-base:https://storage.googleapis.com}") String apiBase) {
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalStateException("app.media.gcs.bucket must be set when app.media.storage=gcs");
        }
        return new GcsMediaStorage(builder.clone(), apiBase, bucket, GcsMediaStorage.metadataServerToken(builder.clone()));
    }

    @Bean
    public ProductMediaRepository productMediaRepository(DatabaseClient databaseClient) {
        return new ProductMediaR2dbcAdapter(databaseClient);
    }

    @Bean
    public ProductMediaService productMediaService(ProductMediaRepository repository, MediaStorage storage, AuditedProductAdmin products,
                                                   TransactionalOperator transactionalOperator, Clock clock) {
        return new ProductMediaService(repository, storage, products, transactionalOperator, clock);
    }

    @Bean
    public OrphanMediaCleaner orphanMediaCleaner(MediaStorage storage, ProductMediaRepository repository, Clock clock,
                                                 @Value("${app.media.orphan-grace:PT1H}") Duration grace) {
        return new OrphanMediaCleaner(storage, repository, clock, grace);
    }
}
