package com.dsports.payment.infrastructure.payment.gateway.razorpay;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class RazorpaySignatureTest {

    private static final byte[] BODY = "{\"event\":\"payment.captured\"}".getBytes(StandardCharsets.UTF_8);

    @Test
    void a_webhook_signed_with_the_secret_verifies_and_any_change_does_not() {
        var signature = RazorpaySignature.sign(BODY, "whsec");
        assertThat(RazorpaySignature.verifyWebhook(BODY, signature, "whsec")).isTrue();
        assertThat(RazorpaySignature.verifyWebhook(BODY, signature.toUpperCase(), "whsec")).as("hex case does not matter").isTrue();
        assertThat(RazorpaySignature.verifyWebhook("{\"event\":\"payment.failed\"}".getBytes(StandardCharsets.UTF_8), signature, "whsec")).isFalse();
        assertThat(RazorpaySignature.verifyWebhook(BODY, signature, "other-secret")).isFalse();
        assertThat(RazorpaySignature.verifyWebhook(BODY, "0".repeat(64), "whsec")).isFalse();
    }

    @Test
    void a_missing_signature_or_secret_never_verifies_even_when_both_are_empty() {
        assertThat(RazorpaySignature.verifyWebhook(BODY, null, "whsec")).isFalse();
        assertThat(RazorpaySignature.verifyWebhook(BODY, "", "whsec")).isFalse();
        assertThat(RazorpaySignature.verifyWebhook(BODY, "0".repeat(64), "")).as("an empty secret is never accepted").isFalse();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> RazorpaySignature.sign(BODY, "")).isInstanceOf(IllegalArgumentException.class);
        assertThat(RazorpaySignature.verifyWebhook(null, "abc", "whsec")).isFalse();
    }

    @Test
    void the_checkout_signature_is_over_order_id_pipe_payment_id() {
        var good = RazorpaySignature.sign("order_1|pay_1".getBytes(StandardCharsets.UTF_8), "keysecret");
        assertThat(RazorpaySignature.verifyCheckout("order_1", "pay_1", good, "keysecret")).isTrue();
        assertThat(RazorpaySignature.verifyCheckout("order_1", "pay_2", good, "keysecret")).isFalse();
        assertThat(RazorpaySignature.verifyCheckout("order_2", "pay_1", good, "keysecret")).isFalse();
        assertThat(RazorpaySignature.verifyCheckout(null, "pay_1", good, "keysecret")).isFalse();
    }
}
