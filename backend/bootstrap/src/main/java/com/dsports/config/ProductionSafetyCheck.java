package com.dsports.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.ArrayList;

/**
 * Refuses to start the {@code prod} profile with a development stand-in: the mock payment gateway would report every payment as successful, and a
 * shared-secret token key is acceptable only when the operator chose it knowingly (JWT_ALGORITHM=HS256 must be set explicitly, see docs/runbook).
 */
@Component
@Profile("prod")
public class ProductionSafetyCheck {

    public ProductionSafetyCheck(@Value("${payment.gateway:mock}") String gateway,
                                 @Value("${app.rate-limit.enabled:true}") boolean rateLimitEnabled,
                                 @Value("${app.jwt.algorithm:HS256}") String algorithm,
                                 @Value("${app.jwt.secret:}") String secret) {
        var problems = problems(gateway, rateLimitEnabled, algorithm, secret);
        if (!problems.isEmpty()) {
            throw new IllegalStateException("The prod profile will not start: " + String.join("; ", problems));
        }
    }

    static java.util.List<String> problems(String gateway, boolean rateLimitEnabled, String algorithm, String secret) {
        var problems = new ArrayList<String>();
        if ("mock".equals(gateway)) {
            problems.add("PAYMENT_GATEWAY=mock approves every payment; set PAYMENT_GATEWAY=razorpay");
        }
        if (!rateLimitEnabled) {
            problems.add("RATE_LIMIT_ENABLED=false switches abuse limits off");
        }
        if ("HS256".equals(algorithm) && secret.getBytes(java.nio.charset.StandardCharsets.UTF_8).length < 32) {
            problems.add("JWT_SECRET must be at least 32 bytes for HS256 (or use JWT_ALGORITHM=RS256 with JWT_PRIVATE_KEY_PEM)");
        }
        return problems;
    }
}
