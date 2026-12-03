package com.dsports.payment.application.payment.usecase;

import com.dsports.payment.application.payment.command.CapturePaymentCommand;
import com.dsports.payment.application.payment.port.PaymentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import java.util.Set;

/**
 * What a verified Razorpay webhook does. Only an event that says the customer has paid ({@code payment.authorized}, {@code payment.captured}, {@code order.paid}) triggers the ordinary,
 * idempotent capture of our payment for that Razorpay order; any other event, or an order we do not know, is acknowledged and ignored. Razorpay retries a webhook that is answered with
 * an error, and may send the same event several times, so every path here is safe to repeat: a payment that is already captured is returned unchanged by the capture use case.
 * The caller verifies the signature first; this class never sees an unverified body.
 */
public class RazorpayWebhookUseCase {

    private static final Logger log = LoggerFactory.getLogger(RazorpayWebhookUseCase.class);
    static final Set<String> PAID_EVENTS = Set.of("payment.authorized", "payment.captured", "order.paid");

    private final PaymentRepository payments;
    private final CapturePaymentUseCase capture;

    public RazorpayWebhookUseCase(PaymentRepository payments, CapturePaymentUseCase capture) {
        this.payments = payments;
        this.capture = capture;
    }

    /** Completes without error for everything that is not ours to act on. */
    public Mono<Void> handle(String event, String razorpayOrderId) {
        if (event == null || !PAID_EVENTS.contains(event) || razorpayOrderId == null || razorpayOrderId.isBlank()) {
            log.info("Razorpay webhook {} ignored", event);
            return Mono.empty();
        }
        return payments.findByGatewayReference(razorpayOrderId)
            .switchIfEmpty(Mono.fromRunnable(() -> log.warn("Razorpay webhook {} for an unknown order was ignored", event)))
            .flatMap(p -> capture.execute(new CapturePaymentCommand(p.getId().value(), p.getUserId())))
            .then();
    }
}
