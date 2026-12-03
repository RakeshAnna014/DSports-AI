package com.dsports.payment.infrastructure.payment.gateway.razorpay;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * The two signatures Razorpay documents, both HMAC-SHA256 in lower-case hex, compared in constant time:
 * a webhook is signed over the raw request body with the webhook secret; a Checkout result is signed over {@code order_id|payment_id} with the key secret.
 * A missing or empty secret or signature never verifies.
 */
public final class RazorpaySignature {

    private RazorpaySignature() {
    }

    public static boolean verifyWebhook(byte[] rawBody, String signature, String webhookSecret) {
        return rawBody != null && matches(rawBody, signature, webhookSecret);
    }

    public static boolean verifyCheckout(String orderId, String paymentId, String signature, String keySecret) {
        if (orderId == null || paymentId == null) {
            return false;
        }
        return matches((orderId + "|" + paymentId).getBytes(StandardCharsets.UTF_8), signature, keySecret);
    }

    public static String sign(byte[] data, String secret) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        }
    }

    private static boolean matches(byte[] data, String signature, String secret) {
        if (signature == null || signature.isBlank() || secret == null || secret.isBlank()) {
            return false;
        }
        var expected = sign(data, secret).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(expected, signature.strip().toLowerCase().getBytes(StandardCharsets.US_ASCII));
    }
}
