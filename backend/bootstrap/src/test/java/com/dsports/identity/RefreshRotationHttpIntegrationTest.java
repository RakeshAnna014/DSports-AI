package com.dsports.identity;

import com.dsports.DSportsApplication;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Refresh-token rotation on the whole application with a throwaway PostgreSQL: every refresh issues a new token and kills the old one, presenting an old token
 * again revokes the whole family, and when ten requests present the same token at once exactly one wins (a stolen token cannot fork the session).
 */
@Tag("integration")
@SpringBootTest(classes = DSportsApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "app.ground.expiry-initial-delay=PT24H", "app.orders.expiry-initial-delay=PT24H", "app.outbox.initial-delay=PT24H", "app.rate-limit.enabled=false"})
class RefreshRotationHttpIntegrationTest {

    private static final String PASSWORD = "Sup3rSecret!pass";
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

    @Autowired private WebTestClient web;

    @SuppressWarnings("unchecked")
    private String loginRefreshToken() {
        var email = "rot-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        web.post().uri("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("email", email, "password", PASSWORD, "firstName", "Rot", "lastName", "Tester")).exchange().expectStatus().isCreated();
        Map<String, Object> body = web.post().uri("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("email", email, "password", PASSWORD)).exchange().expectStatus().isOk().expectBody(Map.class).returnResult().getResponseBody();
        return (String) body.get("refreshToken");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> refresh(String token, int expectedStatus) {
        return web.post().uri("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON).bodyValue(Map.of("refreshToken", token))
            .exchange().expectStatus().isEqualTo(expectedStatus).expectBody(Map.class).returnResult().getResponseBody();
    }

    private int refreshStatus(String token) {
        return web.post().uri("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON).bodyValue(Map.of("refreshToken", token))
            .exchange().returnResult(String.class).getStatus().value();
    }

    @Test
    void every_refresh_issues_a_new_token_and_reusing_the_old_one_revokes_the_family() {
        var first = loginRefreshToken();
        var second = (String) refresh(first, 200).get("refreshToken");
        assertThat(second).isNotEqualTo(first);
        var third = (String) refresh(second, 200).get("refreshToken");
        assertThat(refreshStatus(first)).isEqualTo(401);   // the old token is dead, and that is read as theft
        assertThat(refreshStatus(third)).isEqualTo(401);   // so the newest one is revoked too
    }

    @Test
    void ten_requests_with_the_same_token_at_once_produce_exactly_one_new_token() throws Exception {
        var token = loginRefreshToken();
        var pool = Executors.newFixedThreadPool(10);
        var start = new CountDownLatch(1);
        var futures = new ArrayList<CompletableFuture<Integer>>();
        for (int i = 0; i < 10; i++) {
            futures.add(CompletableFuture.supplyAsync(() -> {
                try { start.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                return refreshStatus(token);
            }, pool));
        }
        start.countDown();
        var statuses = futures.stream().map(CompletableFuture::join).toList();
        pool.shutdown();
        assertThat(statuses.stream().filter(s -> s == 200).count()).isEqualTo(1);
        assertThat(statuses.stream().filter(s -> s == 401).count()).isEqualTo(9);
    }
}
