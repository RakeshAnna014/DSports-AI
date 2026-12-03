package com.dsports.payment.infrastructure.payment.gateway.razorpay;

import com.dsports.payment.application.payment.port.PaymentGateway;
import com.dsports.payment.domain.payment.model.Money;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Razorpay behind the {@link PaymentGateway} port, for test and live keys alike (the keys decide which). The customer pays in Razorpay Checkout in the browser; this class only
 * talks to Razorpay's server API with HTTP Basic (key id : key secret).
 * <ul>
 *   <li><b>initiate</b> creates a Razorpay <i>order</i> (amount in the smallest unit, the payment reference as the receipt). Its id is the gateway reference.</li>
 *   <li><b>capture</b> looks at the payments made against that order: an already captured one is returned as it is (idempotent); an authorised one is captured; none yet is a clear "not paid yet".</li>
 *   <li><b>refund</b> refunds the captured payment; the idempotency key is stored in the refund's notes and looked up first, so repeating a request never refunds twice.</li>
 *   <li><b>cancel</b> does nothing remote: an unpaid order simply expires, and Razorpay returns an authorised, uncaptured payment on its own.</li>
 * </ul>
 * A refusal from Razorpay (a 4xx with an error description) is a declined {@link GatewayResult}; a network problem or a 5xx is an error, which the use cases report as "gateway unavailable, retry".
 * This adapter has been exercised against a local fake of Razorpay's HTTP API only, never against a real Razorpay account.
 */
public class RazorpayPaymentGateway implements PaymentGateway {

    private static final Logger log = LoggerFactory.getLogger(RazorpayPaymentGateway.class);

    private final WebClient client;

    public RazorpayPaymentGateway(WebClient.Builder builder, String baseUrl, String keyId, String keySecret) {
        this.client = builder.baseUrl(baseUrl)
            .defaultHeaders(h -> h.setBasicAuth(keyId, keySecret))
            .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
            .build();
    }

    @Override
    public Mono<GatewayResult> initiatePayment(InitiatePaymentRequest request) {
        var body = Map.of("amount", minorUnits(request.amount()), "currency", request.amount().currency(), "receipt", receipt(request.paymentReference().value()),
            "notes", Map.of("description", request.description() == null ? "" : request.description()));
        return post("/v1/orders", body).map(order -> new GatewayResult(true, order.path("id").asText(), order.path("id").asText(), "Razorpay order created"))
            .onErrorResume(Declined.class, d -> Mono.just(declined(d)));
    }

    @Override
    public Mono<GatewayResult> capturePayment(String orderId) {
        return get("/v1/orders/" + orderId + "/payments").flatMap(list -> {
            var captured = find(list, "captured");
            if (captured != null) {
                return Mono.just(new GatewayResult(true, captured.path("id").asText(), orderId, "Payment already captured"));
            }
            var authorised = find(list, "authorized");
            if (authorised == null) {
                return Mono.just(new GatewayResult(false, null, orderId, "The customer has not completed the payment yet"));
            }
            var capture = Map.of("amount", authorised.path("amount").asLong(), "currency", authorised.path("currency").asText());
            return post("/v1/payments/" + authorised.path("id").asText() + "/capture", capture)
                .map(done -> new GatewayResult(true, done.path("id").asText(), orderId, "Payment captured"));
        }).onErrorResume(Declined.class, d -> Mono.just(declined(d)));
    }

    @Override
    public Mono<GatewayResult> cancelPayment(String orderId) {
        return Mono.just(new GatewayResult(true, null, orderId, "Nothing to cancel at Razorpay: an unpaid order expires and an uncaptured payment is returned automatically"));
    }

    @Override
    public Mono<GatewayResult> refundPayment(String orderId, Money amount, String idempotencyKey) {
        return get("/v1/orders/" + orderId + "/payments").flatMap(list -> {
            var captured = find(list, "captured");
            if (captured == null) {
                return Mono.just(new GatewayResult(false, null, orderId, "There is no captured payment to refund"));
            }
            var paymentId = captured.path("id").asText();
            return get("/v1/payments/" + paymentId + "/refunds").flatMap(refunds -> {
                for (var refund : refunds.path("items")) {
                    if (idempotencyKey.equals(refund.path("notes").path("idempotency_key").asText(null))) {
                        return Mono.just(new GatewayResult(true, refund.path("id").asText(), orderId, "Refund already made"));
                    }
                }
                var body = Map.of("amount", minorUnits(amount), "notes", Map.of("idempotency_key", idempotencyKey), "receipt", receipt(idempotencyKey));
                return post("/v1/payments/" + paymentId + "/refund", body).map(r -> new GatewayResult(true, r.path("id").asText(), orderId, "Refund completed"));
            });
        }).onErrorResume(Declined.class, d -> Mono.just(declined(d)));
    }

    @Override
    public Mono<GatewayStatus> getPaymentStatus(String orderId) {
        return get("/v1/orders/" + orderId).map(order -> new GatewayStatus("paid".equals(order.path("status").asText()) ? "CAPTURED" : order.path("status").asText().toUpperCase(), null, orderId));
    }

    // ---- HTTP ----

    private Mono<JsonNode> get(String path) {
        return client.get().uri(path).retrieve().bodyToMono(JsonNode.class).onErrorMap(WebClientResponseException.class, RazorpayPaymentGateway::translate);
    }

    private Mono<JsonNode> post(String path, Object body) {
        return client.post().uri(path).contentType(MediaType.APPLICATION_JSON).bodyValue(body).retrieve().bodyToMono(JsonNode.class)
            .onErrorMap(WebClientResponseException.class, RazorpayPaymentGateway::translate);
    }

    /** A 4xx is Razorpay saying no (with a reason we can show); anything else stays an error. The response body is never logged in full: it can carry customer data. */
    private static Throwable translate(WebClientResponseException e) {
        HttpStatusCode status = e.getStatusCode();
        if (status.is4xxClientError()) {
            String description = "The payment was declined";
            try {
                var text = e.getResponseBodyAs(JsonNode.class);
                if (text != null && text.path("error").path("description").isTextual()) {
                    description = text.path("error").path("description").asText();
                }
            } catch (RuntimeException ignored) {
                // keep the generic sentence
            }
            log.warn("Razorpay refused a request with HTTP {}", status.value());
            return new Declined(description);
        }
        log.error("Razorpay answered HTTP {}", status.value());
        return e;
    }

    private static final class Declined extends RuntimeException {
        Declined(String message) {
            super(message, null, false, false);
        }
    }

    private static GatewayResult declined(Declined d) {
        return new GatewayResult(false, null, null, d.getMessage());
    }

    private static JsonNode find(JsonNode list, String status) {
        for (var item : list.path("items")) {
            if (status.equals(item.path("status").asText())) {
                return item;
            }
        }
        return null;
    }

    /** The smallest currency unit (paise for INR). A fraction of a unit is a programming error, not something to round. */
    static long minorUnits(Money money) {
        return money.amount().multiply(BigDecimal.valueOf(100)).longValueExact();
    }

    /** Razorpay receipts are at most 40 characters. */
    private static String receipt(String value) {
        return value.length() <= 40 ? value : value.substring(0, 40);
    }
}
