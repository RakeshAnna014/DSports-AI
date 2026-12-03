package com.dsports.identity.infrastructure.security;

import com.dsports.identity.domain.model.CustomerName;
import com.dsports.identity.domain.model.Email;
import com.dsports.identity.domain.model.User;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Base64;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** RS256 mode: tokens are signed with a private key and verified with the public key (published as a JWK); nothing else is accepted. */
class JwtRs256Test {

    private static KeyPair pair;
    private static KeyPair otherPair;
    private final User user = User.register(Email.from("rs@example.com"), CustomerName.of("Rs", "User"), "hashed");

    @BeforeAll
    static void keys() throws Exception {
        var gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        pair = gen.generateKeyPair();
        otherPair = gen.generateKeyPair();
    }

    private JwtTokenProvider provider(KeyPair k) {
        return JwtTokenProvider.rsa(k.getPrivate(), Duration.ofMinutes(15), Duration.ofDays(7), "dsports", "dsports-api");
    }

    @Test
    void a_token_signed_with_the_private_key_verifies_and_names_its_key() {
        var provider = provider(pair);
        var token = provider.generateAccessToken(user);
        assertThat(provider.extractUserId(token)).isEqualTo(user.getId().value().toString());
        var header = new String(Base64.getUrlDecoder().decode(token.split("[.]")[0]), StandardCharsets.UTF_8);
        assertThat(header).contains("\"alg\":\"RS256\"").contains("\"kid\":\"" + ((String) ((java.util.Map<?, ?>) ((java.util.List<?>) provider.jwks().get("keys")).get(0)).get("kid")) + "\"");
    }

    @Test
    void a_token_from_another_key_is_refused() {
        var token = provider(otherPair).generateAccessToken(user);
        assertThatThrownBy(() -> provider(pair).validate(token)).isInstanceOf(JwtTokenProvider.JwtValidationException.class);
    }

    @Test
    void an_hmac_token_signed_with_the_public_key_bytes_is_refused_the_classic_algorithm_confusion() {
        var forged = Jwts.builder().issuer("dsports").audience().add("dsports-api").and().subject(user.getId().value().toString()).claim("roles", java.util.List.of("ADMIN"))
            .expiration(new Date(System.currentTimeMillis() + 60_000))
            .signWith(Keys.hmacShaKeyFor(java.util.Arrays.copyOf(pair.getPublic().getEncoded(), 64))).compact();
        assertThatThrownBy(() -> provider(pair).validate(forged)).isInstanceOf(JwtTokenProvider.JwtValidationException.class);
    }

    @Test
    void the_published_key_set_has_only_public_parts() {
        var text = provider(pair).jwks().toString();
        assertThat(text).contains("kty=RSA").contains("alg=RS256").contains("use=sig").contains("n=").contains("e=");
        for (var secret : new String[]{"d=", "p=", "q=", "dp=", "dq=", "qi="}) {
            assertThat(text).doesNotContain(", " + secret).doesNotContain("{" + secret);
        }
    }

    @Test
    void hmac_mode_publishes_no_keys() {
        var hmac = new JwtTokenProvider("this-is-a-secret-key-that-is-long-enough-for-hs256-algorithm-123456", Duration.ofMinutes(15), Duration.ofDays(7));
        assertThat((java.util.List<?>) hmac.jwks().get("keys")).isEmpty();
        assertThat(hmac.isAsymmetric()).isFalse();
    }

    @Test
    void a_key_under_2048_bits_or_a_missing_key_is_refused() throws Exception {
        var gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(1024);
        var weak = gen.generateKeyPair();
        assertThatThrownBy(() -> provider(weak)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("2048");
        assertThatThrownBy(() -> RsaKeys.privateKeyFromPem("")).isInstanceOf(IllegalStateException.class).hasMessageContaining("JWT_PRIVATE_KEY_PEM");
        assertThatThrownBy(() -> RsaKeys.privateKeyFromPem("not a key")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void a_pem_with_escaped_newlines_loads() {
        var pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8)).encodeToString(pair.getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----";
        assertThat(RsaKeys.privateKeyFromPem(pem.replace("\n", "\n")).getEncoded()).isEqualTo(pair.getPrivate().getEncoded());
    }
}
