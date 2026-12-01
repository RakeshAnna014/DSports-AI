package com.dsports.outbox;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.test.StepVerifier;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiIndexClientTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef-secret";
    private HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final AtomicInteger status = new AtomicInteger(200);

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            requests.add(ex.getRequestMethod() + " " + ex.getRequestURI().getPath() + " secret=" + ex.getRequestHeaders().getFirst("X-Internal-Secret"));
            ex.sendResponseHeaders(status.get(), -1);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    void sendsOnePostWithTheSharedSecretToTheInternalPath() {
        var id = UUID.randomUUID();
        var client = new AiIndexClient(WebClient.builder(), url(), SECRET, Duration.ofSeconds(5));

        StepVerifier.create(client.reindexProduct(id)).verifyComplete();

        assertThat(requests).containsExactly("POST /internal/v1/index/products/" + id + " secret=" + SECRET);
    }

    @Test
    void aRefusalOrAnErrorFromTheAiServiceFailsSoTheOutboxRetries() {
        var client = new AiIndexClient(WebClient.builder(), url(), SECRET, Duration.ofSeconds(5));
        for (var code : List.of(403, 500, 503)) {
            status.set(code);
            StepVerifier.create(client.reindexProduct(UUID.randomUUID())).expectError().verify();
        }
    }

    @Test
    void withoutAServiceAddressNothingIsSentAndNothingFails() {
        var client = new AiIndexClient(WebClient.builder(), "", "", Duration.ofSeconds(5));
        assertThat(client.enabled()).isFalse();
        StepVerifier.create(client.reindexProduct(UUID.randomUUID())).verifyComplete();
        assertThat(requests).isEmpty();
    }

    @Test
    void aMissingOrShortSecretIsRefusedAtStartupWhenTheServiceIsConfigured() {
        assertThatThrownBy(() -> new AiIndexClient(WebClient.builder(), url(), "", Duration.ofSeconds(5))).isInstanceOf(IllegalStateException.class).hasMessageContaining("32");
        assertThatThrownBy(() -> new AiIndexClient(WebClient.builder(), url(), "too-short", Duration.ofSeconds(5))).isInstanceOf(IllegalStateException.class);
        assertThat(requests).isEmpty();
    }
}
