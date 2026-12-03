package com.dsports.config;

import com.dsports.payment.application.payment.port.PaymentGateway;
import com.dsports.payment.application.payment.port.PaymentRepository;
import com.dsports.payment.application.payment.usecase.CapturePaymentUseCase;
import com.dsports.payment.application.payment.usecase.RazorpayWebhookUseCase;
import com.dsports.payment.infrastructure.payment.gateway.razorpay.RazorpayPaymentGateway;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * Switches payments from the in-process mock to Razorpay with {@code payment.gateway=razorpay}. The keys come only from the environment
 * ({@code RAZORPAY_KEY_ID}, {@code RAZORPAY_KEY_SECRET}, {@code RAZORPAY_WEBHOOK_SECRET}); with the setting on and a key missing the application refuses to start.
 * Test keys (rzp_test_...) and live keys use the same code; the keys decide which.
 */
@Configuration
@ConditionalOnProperty(name = "payment.gateway", havingValue = "razorpay")
public class RazorpayConfig {

    @Bean
    public PaymentGateway razorpayPaymentGateway(WebClient.Builder builder,
                                                 @Value("${payment.razorpay.base-url:https://api.razorpay.com}") String baseUrl,
                                                 @Value("${payment.razorpay.key-id:}") String keyId,
                                                 @Value("${payment.razorpay.key-secret:}") String keySecret,
                                                 @Value("${payment.razorpay.webhook-secret:}") String webhookSecret) {
        if (keyId.isBlank() || keySecret.isBlank() || webhookSecret.isBlank()) {
            throw new IllegalStateException("payment.gateway=razorpay needs RAZORPAY_KEY_ID, RAZORPAY_KEY_SECRET and RAZORPAY_WEBHOOK_SECRET in the environment");
        }
        return new RazorpayPaymentGateway(builder, baseUrl, keyId, keySecret);
    }

    @Bean
    public RazorpayWebhookUseCase razorpayWebhookUseCase(PaymentRepository paymentRepository, CapturePaymentUseCase capturePaymentUseCase) {
        return new RazorpayWebhookUseCase(paymentRepository, capturePaymentUseCase);
    }
}
