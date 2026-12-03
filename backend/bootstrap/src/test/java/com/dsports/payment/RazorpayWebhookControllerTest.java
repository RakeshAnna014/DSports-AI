package com.dsports.payment;

import com.dsports.payment.application.payment.usecase.RazorpayWebhookUseCase;
import com.dsports.payment.infrastructure.payment.gateway.razorpay.RazorpaySignature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** The webhook accepts only a correctly signed body, reads the order id from either event shape, and does nothing for an unsigned or tampered request. */
class RazorpayWebhookControllerTest {

    private static final String SECRET = "whsec_test";
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<String> seen = new AtomicReference<>();
    private final RazorpayWebhookUseCase useCase = new RazorpayWebhookUseCase(null, null) {
        @Override
        public Mono<Void> handle(String event, String orderId) {
            calls.incrementAndGet();
            seen.set(event + "|" + orderId);
            return Mono.empty();
        }
    };
    private final WebTestClient web = WebTestClient.bindToController(new RazorpayWebhookController(useCase, new ObjectMapper(), SECRET)).build();

    private WebTestClient.ResponseSpec post(String body, String signature) {
        var spec = web.post().uri("/api/v1/payments/razorpay/webhook").bodyValue(body.getBytes(StandardCharsets.UTF_8));
        if (signature != null) {
            spec = spec.header("X-Razorpay-Signature", signature);
        }
        return spec.exchange();
    }

    private static String sign(String body) {
        return RazorpaySignature.sign(body.getBytes(StandardCharsets.UTF_8), SECRET);
    }

    @Test
    void a_signed_payment_event_is_handled_with_the_razorpay_order_id() {
        var body = "{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_1\",\"order_id\":\"order_9\"}}}}";
        post(body, sign(body)).expectStatus().isOk();
        assertThat(seen.get()).isEqualTo("payment.captured|order_9");
    }

    @Test
    void an_order_paid_event_uses_the_order_entity_id() {
        var body = "{\"event\":\"order.paid\",\"payload\":{\"order\":{\"entity\":{\"id\":\"order_7\"}}}}";
        post(body, sign(body)).expectStatus().isOk();
        assertThat(seen.get()).isEqualTo("order.paid|order_7");
    }

    @Test
    void a_missing_wrong_or_tampered_signature_is_a_plain_400_and_nothing_is_handled() {
        var body = "{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":{\"order_id\":\"order_9\"}}}}";
        post(body, null).expectStatus().isBadRequest();
        post(body, "deadbeef").expectStatus().isBadRequest();
        post(body.replace("order_9", "order_1"), sign(body)).expectStatus().isBadRequest();
        assertThat(calls.get()).isZero();
    }

    @Test
    void a_signed_body_that_is_not_json_is_a_400() {
        var body = "not json";
        post(body, sign(body)).expectStatus().isBadRequest();
        assertThat(calls.get()).isZero();
    }
}
