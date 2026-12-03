package com.dsports.identity.infrastructure.security;

import com.dsports.identity.application.port.TokenProvider;
import com.dsports.identity.domain.model.User;
import com.dsports.identity.domain.model.UserRole;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.security.KeyFactory;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

public class JwtTokenProvider implements TokenProvider {

    private final SecretKey secretKey;
    /** Set only in RS256 mode: the private key signs, the public key verifies and is published as a JWK so other services can verify without any shared secret. */
    private final PrivateKey privateKey;
    private final RSAPublicKey publicKey;
    private final String keyId;
    private final Duration accessTokenExpiration;
    private final Duration refreshTokenExpiration;
    private final String issuer;
    private final String audience;

    public static final String DEFAULT_ISSUER = "dsports";
    public static final String DEFAULT_AUDIENCE = "dsports-api";

    public JwtTokenProvider(String secret, Duration accessTokenExpiration, Duration refreshTokenExpiration) {
        this(secret, accessTokenExpiration, refreshTokenExpiration, DEFAULT_ISSUER, DEFAULT_AUDIENCE);
    }

    /** Access tokens name their issuer and audience, and both are required on validation: a validly signed token minted for another service is refused. */
    public JwtTokenProvider(String secret, Duration accessTokenExpiration, Duration refreshTokenExpiration, String issuer, String audience) {
        if (secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("JWT secret must be at least 256 bits (32 characters)");
        }
        this.secretKey = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.privateKey = null;
        this.publicKey = null;
        this.keyId = null;
        this.accessTokenExpiration = accessTokenExpiration;
        this.refreshTokenExpiration = refreshTokenExpiration;
        if (issuer == null || issuer.isBlank() || audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("JWT issuer and audience must not be blank");
        }
        this.issuer = issuer;
        this.audience = audience;
    }


    /**
     * RS256 mode. Only an RSA private key of at least 2048 bits (with its CRT parameters, as a PKCS#8 key has) is accepted; the public key is derived from it, so there is one
     * secret to keep. Tokens carry a {@code kid} (a fingerprint of the public key) and are verified only against that public key: an HMAC token, whatever it was signed with, is refused.
     */
    public static JwtTokenProvider rsa(PrivateKey privateKey, Duration accessTokenExpiration, Duration refreshTokenExpiration, String issuer, String audience) {
        if (!(privateKey instanceof RSAPrivateCrtKey crt)) {
            throw new IllegalArgumentException("JWT private key must be an RSA private key");
        }
        if (crt.getModulus().bitLength() < 2048) {
            throw new IllegalArgumentException("JWT RSA key must be at least 2048 bits");
        }
        try {
            var pub = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(crt.getModulus(), crt.getPublicExponent()));
            return new JwtTokenProvider(privateKey, pub, accessTokenExpiration, refreshTokenExpiration, issuer, audience);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalArgumentException("JWT RSA key is not usable", e);
        }
    }

    private JwtTokenProvider(PrivateKey privateKey, RSAPublicKey publicKey, Duration accessTokenExpiration, Duration refreshTokenExpiration, String issuer, String audience) {
        if (issuer == null || issuer.isBlank() || audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("JWT issuer and audience must not be blank");
        }
        this.secretKey = null;
        this.privateKey = privateKey;
        this.publicKey = publicKey;
        this.keyId = fingerprint(publicKey);
        this.accessTokenExpiration = accessTokenExpiration;
        this.refreshTokenExpiration = refreshTokenExpiration;
        this.issuer = issuer;
        this.audience = audience;
    }

    private static String fingerprint(RSAPublicKey key) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(key.getModulus().toByteArray());
            return HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The public key as a JSON Web Key (RFC 7517), or empty in HMAC mode where there is nothing to publish. Never contains private material. */
    public Map<String, Object> jwks() {
        var keys = new java.util.ArrayList<Map<String, Object>>();
        if (publicKey != null) {
            var jwk = new LinkedHashMap<String, Object>();
            jwk.put("kty", "RSA");
            jwk.put("use", "sig");
            jwk.put("alg", "RS256");
            jwk.put("kid", keyId);
            jwk.put("n", unsigned(publicKey.getModulus()));
            jwk.put("e", unsigned(publicKey.getPublicExponent()));
            keys.add(jwk);
        }
        return Map.of("keys", keys);
    }

    private static String unsigned(BigInteger value) {
        var bytes = value.toByteArray();
        int start = bytes.length > 1 && bytes[0] == 0 ? 1 : 0;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(java.util.Arrays.copyOfRange(bytes, start, bytes.length));
    }

    public boolean isAsymmetric() {
        return privateKey != null;
    }

    public String generateAccessToken(User user) {
        var now = Instant.now();
        var roles = user.getRoles().stream()
                .map(UserRole::name)
                .toList();

        var builder = Jwts.builder();
        if (privateKey != null) {
            builder.header().keyId(keyId).and();
        }
        builder
                .id(UUID.randomUUID().toString())
                .issuer(issuer)
                .audience().add(audience).and()
                .subject(user.getId().value().toString())
                .claim("email", user.getEmail().value())
                .claim("roles", roles)
                .claim("provider", user.getAuthProviders().stream()
                        .findFirst()
                        .map(Object::toString)
                        .orElse("EMAIL"))
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(accessTokenExpiration)));
        return (privateKey != null ? builder.signWith(privateKey, Jwts.SIG.RS256) : builder.signWith(secretKey)).compact();
    }

    public String generateRefreshToken() {
        return UUID.randomUUID().toString() + "-" + UUID.randomUUID().toString();
    }

    public Duration getRefreshTokenExpiration() {
        return refreshTokenExpiration;
    }

    public Claims validate(String token) {
        try {
            var parser = publicKey != null ? Jwts.parser().verifyWith(publicKey) : Jwts.parser().verifyWith(secretKey);
            return parser
                    .requireIssuer(issuer)
                    .requireAudience(audience)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
        } catch (ExpiredJwtException e) {
            throw new JwtValidationException("Token has expired", e);
        } catch (JwtException e) {
            throw new JwtValidationException("Invalid token", e);
        }
    }

    public String extractUserId(String token) {
        return validate(token).getSubject();
    }

    public List<String> extractRoles(String token) {
        @SuppressWarnings("unchecked")
        var roles = validate(token).get("roles", List.class);
        return roles.stream().map(Object::toString).toList();
    }

    public Instant extractExpiration(String token) {
        return validate(token).getExpiration().toInstant();
    }

    public static class JwtValidationException extends RuntimeException {
        public JwtValidationException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
