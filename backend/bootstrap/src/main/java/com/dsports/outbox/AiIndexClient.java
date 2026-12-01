package com.dsports.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.UUID;

/**
 * Tells the AI service to bring its product index in line with the catalog for one product.
 * <p>
 * The call is made by the outbox dispatcher, never inside a customer request, and is authenticated with a shared secret
 * ({@code AI_INTERNAL_SECRET}, at least 32 characters) that only the backend and the AI service know. When
 * {@code AI_SERVICE_URL} is not set the AI service is simply not part of this deployment and nothing is sent.
 * The AI service decides for itself whether to index or remove the product by reading the public catalog, so a stale or
 * replayed message can never publish anything.
 */
@Component
public class AiIndexClient {

    static final int MIN_SECRET_LENGTH = 32;
    private static final Logger log = LoggerFactory.getLogger(AiIndexClient.class);

    private final WebClient client;
    private final String secret;
    private final Duration timeout;

    public AiIndexClient(WebClient.Builder builder,
                         @Value("${app.ai-service.url:}") String baseUrl,
                         @Value("${app.ai-service.internal-secret:}") String secret,
                         @Value("${app.ai-service.timeout:PT10S}") Duration timeout) {
        this.secret = secret == null ? "" : secret;
        this.timeout = timeout;
        if (baseUrl == null || baseUrl.isBlank()) {
            this.client = null;
            log.info("AI service not configured (AI_SERVICE_URL empty): product index updates are skipped");
        } else {
            if (this.secret.length() < MIN_SECRET_LENGTH) {
                throw new IllegalStateException("AI_INTERNAL_SECRET must be at least " + MIN_SECRET_LENGTH + " characters when AI_SERVICE_URL is set");
            }
            this.client = builder.clone().baseUrl(baseUrl).build();
        }
    }

    public boolean enabled() {
        return client != null;
    }

    /** Completes when the AI service has applied the change; errors (and so a retry with back-off) when it has not. */
    public Mono<Void> reindexProduct(UUID productId) {
        if (client == null) {
            return Mono.empty();
        }
        return client.post().uri("/internal/v1/index/products/{id}", productId)
            .header("X-Internal-Secret", secret)
            .accept(MediaType.APPLICATION_JSON)
            .retrieve().toBodilessEntity().timeout(timeout).then();
    }
}
