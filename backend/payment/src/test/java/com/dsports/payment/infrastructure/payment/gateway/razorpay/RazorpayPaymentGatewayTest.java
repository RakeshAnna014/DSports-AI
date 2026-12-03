package com.dsports.payment.infrastructure.payment.gateway.razorpay;

import com.dsports.payment.application.payment.port.PaymentGateway.InitiatePaymentRequest;
import com.dsports.payment.domain.payment.model.Money;
import com.dsports.payment.domain.payment.model.PaymentReference;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The Razorpay adapter against a local fake of the parts of Razorpay's HTTP API it uses (never a real account): requests, idempotency, refusals and errors. */
class RazorpayPaymentGatewayTest {

    private HttpServer server;
    private RazorpayPaymentGateway gateway;
    private final List<String> calls = new ArrayList<>();
    private final AtomicReference<String> lastBody = new AtomicReference<>("");
    private final AtomicReference<String> lastAuth = new AtomicReference<>("");
    private String orderPayments = "{\"items\":[]}";
    private String refunds = "{\"items\":[]}";
    private int ordersStatus = 200;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            var path = exchange.getRequestURI().getPath();
            calls.add(exchange.getRequestMethod() + " " + path);
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            lastAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            int status = 200;
            String body;
            if (path.equals("/v1/orders") && exchange.getRequestMethod().equals("POST")) {
                status = ordersStatus;
                body = ordersStatus == 200 ? "{\"id\":\"order_1\",\"status\":\"created\"}" : ordersStatus == 400 ? "{\"error\":{\"code\":\"BAD_REQUEST_ERROR\",\"description\":\"Amount too small\"}}" : "{}";
            } else if (path.equals("/v1/orders/order_1/payments")) {
                body = orderPayments;
            } else if (path.equals("/v1/orders/order_1")) {
                body = "{\"id\":\"order_1\",\"status\":\"paid\"}";
            } else if (path.endsWith("/capture")) {
                body = "{\"id\":\"pay_1\",\"status\":\"captured\"}";
            } else if (path.endsWith("/refunds")) {
                body = refunds;
            } else if (path.endsWith("/refund")) {
                body = "{\"id\":\"rfnd_1\"}";
            } else {
                status = 404;
                body = "{}";
            }
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        gateway = new RazorpayPaymentGateway(WebClient.builder(), "http://127.0.0.1:" + server.getAddress().getPort(), "rzp_test_key", "secret");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static Money inr(String amount) {
        return new Money(new java.math.BigDecimal(amount), "INR");
    }

    @Test
    void creating_an_order_sends_paise_basic_auth_and_the_payment_reference_as_receipt() {
        var result = gateway.initiatePayment(new InitiatePaymentRequest(PaymentReference.generate(), inr("499.50"), "Payment for order x")).block();
        assertThat(result.success()).isTrue();
        assertThat(result.gatewayReference()).isEqualTo("order_1");
        assertThat(lastBody.get()).contains("\"amount\":49950").contains("\"currency\":\"INR\"").contains("\"receipt\"");
        assertThat(lastAuth.get()).isEqualTo("Basic " + Base64.getEncoder().encodeToString("rzp_test_key:secret".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void a_refusal_from_razorpay_is_a_declined_result_with_its_reason_not_an_error() {
        ordersStatus = 400;
        var result = gateway.initiatePayment(new InitiatePaymentRequest(PaymentReference.generate(), inr("0.50"), "x")).block();
        assertThat(result.success()).isFalse();
        assertThat(result.message()).isEqualTo("Amount too small");
    }

    @Test
    void a_razorpay_server_error_is_an_error_so_the_caller_can_retry() {
        ordersStatus = 500;
        assertThatThrownBy(() -> gateway.initiatePayment(new InitiatePaymentRequest(PaymentReference.generate(), inr("10"), "x")).block()).isNotNull();
    }

    @Test
    void capturing_an_authorised_payment_captures_it_once_and_an_already_captured_one_is_returned_as_it_is() {
        orderPayments = "{\"items\":[{\"id\":\"pay_1\",\"status\":\"authorized\",\"amount\":49950,\"currency\":\"INR\"}]}";
        var first = gateway.capturePayment("order_1").block();
        assertThat(first.success()).isTrue();
        assertThat(calls).contains("POST /v1/payments/pay_1/capture");
        assertThat(lastBody.get()).contains("\"amount\":49950");

        calls.clear();
        orderPayments = "{\"items\":[{\"id\":\"pay_1\",\"status\":\"captured\",\"amount\":49950,\"currency\":\"INR\"}]}";
        var again = gateway.capturePayment("order_1").block();
        assertThat(again.success()).isTrue();
        assertThat(again.message()).contains("already captured");
        assertThat(calls).noneMatch(c -> c.endsWith("/capture"));
    }

    @Test
    void capturing_before_the_customer_has_paid_is_a_clear_no_and_captures_nothing() {
        var result = gateway.capturePayment("order_1").block();
        assertThat(result.success()).isFalse();
        assertThat(result.message()).contains("not completed the payment");
        assertThat(calls).noneMatch(c -> c.endsWith("/capture"));
    }

    @Test
    void a_refund_is_made_once_per_idempotency_key() {
        orderPayments = "{\"items\":[{\"id\":\"pay_1\",\"status\":\"captured\",\"amount\":49950,\"currency\":\"INR\"}]}";
        var first = gateway.refundPayment("order_1", inr("100.00"), "refund-key-1").block();
        assertThat(first.success()).isTrue();
        assertThat(calls).contains("POST /v1/payments/pay_1/refund");
        assertThat(lastBody.get()).contains("\"amount\":10000").contains("refund-key-1");

        calls.clear();
        refunds = "{\"items\":[{\"id\":\"rfnd_1\",\"notes\":{\"idempotency_key\":\"refund-key-1\"}}]}";
        var repeat = gateway.refundPayment("order_1", inr("100.00"), "refund-key-1").block();
        assertThat(repeat.success()).isTrue();
        assertThat(repeat.message()).contains("already made");
        assertThat(calls).noneMatch(c -> c.endsWith("/refund"));
    }

    @Test
    void refunding_with_no_captured_payment_is_refused() {
        var result = gateway.refundPayment("order_1", inr("1.00"), "k").block();
        assertThat(result.success()).isFalse();
    }

    @Test
    void a_paid_order_reads_as_captured_and_cancel_calls_nothing() {
        assertThat(gateway.getPaymentStatus("order_1").block().status()).isEqualTo("CAPTURED");
        calls.clear();
        assertThat(gateway.cancelPayment("order_1").block().success()).isTrue();
        assertThat(calls).isEmpty();
    }

    @Test
    void an_amount_with_a_fraction_of_a_paisa_is_refused_not_rounded() {
        assertThatThrownBy(() -> RazorpayPaymentGateway.minorUnits(inr("1.005"))).isInstanceOf(ArithmeticException.class);
    }
}
