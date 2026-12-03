package com.dsports.payment;

import com.dsports.payment.application.payment.usecase.RazorpayWebhookUseCase;
import com.dsports.payment.infrastructure.payment.gateway.razorpay.RazorpaySignature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

/**
 * Razorpay's webhook. It carries no sign-in: the proof is the {@code X-Razorpay-Signature} header, an HMAC-SHA256 of the raw body with the webhook secret, checked before the body is parsed.
 * A missing, wrong or unverifiable signature is one plain 400 and nothing is read. Only exists when {@code payment.gateway=razorpay}.
 */
@RestController
@RequestMapping(path = "/api/v1/payments/razorpay", produces = MediaType.APPLICATION_JSON_VALUE)
@ConditionalOnProperty(name = "payment.gateway", havingValue = "razorpay")
@Tag(name = "Payments (Razorpay webhook)")
public class RazorpayWebhookController {

    private static final Logger log = LoggerFactory.getLogger(RazorpayWebhookController.class);

    private final RazorpayWebhookUseCase webhook;
    private final ObjectMapper mapper;
    private final String secret;

    public RazorpayWebhookController(RazorpayWebhookUseCase webhook, ObjectMapper mapper, @Value("${payment.razorpay.webhook-secret:}") String secret) {
        this.webhook = webhook;
        this.mapper = mapper;
        this.secret = secret;
    }

    @PostMapping(path = "/webhook", consumes = MediaType.ALL_VALUE)
    @ResponseStatus(HttpStatus.OK)
    @Operation(summary = "Razorpay webhook", description = "Called by Razorpay, not by browsers. Verified by signature. Safe to deliver more than once.")
    public Mono<Void> receive(@RequestBody byte[] body, @RequestHeader(name = "X-Razorpay-Signature", required = false) String signature) {
        if (!RazorpaySignature.verifyWebhook(body, signature, secret)) {
            log.warn("Razorpay webhook refused: signature missing or wrong");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid signature");
        }
        JsonNode root;
        try {
            root = mapper.readTree(body);
        } catch (java.io.IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid body");
        }
        var event = root.path("event").asText(null);
        var orderId = root.path("payload").path("payment").path("entity").path("order_id").asText(root.path("payload").path("order").path("entity").path("id").asText(null));
        return webhook.handle(event, orderId);
    }
}
