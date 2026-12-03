package com.dsports.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductionSafetyCheckTest {

    private static final String LONG = "s".repeat(40);

    @Test
    void a_real_gateway_with_limits_on_and_a_strong_key_starts() {
        assertThat(ProductionSafetyCheck.problems("razorpay", true, "HS256", LONG)).isEmpty();
        assertThat(ProductionSafetyCheck.problems("razorpay", true, "RS256", "")).isEmpty();
    }

    @Test
    void the_mock_gateway_switched_off_limits_and_a_weak_secret_are_each_named() {
        assertThat(ProductionSafetyCheck.problems("mock", false, "HS256", "short")).hasSize(3);
    }

    @Test
    void the_constructor_refuses_to_start() {
        assertThatThrownBy(() -> new ProductionSafetyCheck("mock", true, "RS256", "")).isInstanceOf(IllegalStateException.class).hasMessageContaining("PAYMENT_GATEWAY");
    }
}
