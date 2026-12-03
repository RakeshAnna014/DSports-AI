package com.dsports.security;

import com.dsports.identity.infrastructure.security.JwtTokenProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Map;

/** The public key set other services use to verify access tokens (RS256 mode). Public by design; holds public parts only, and is an empty set in the default HS256 mode. */
@RestController
@Tag(name = "Security")
public class JwksController {

    private final JwtTokenProvider tokens;

    public JwksController(JwtTokenProvider tokens) {
        this.tokens = tokens;
    }

    @GetMapping(path = "/.well-known/jwks.json", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Public keys for verifying access tokens", description = "RFC 7517 JSON Web Key Set. Empty unless the backend signs with RS256.")
    public ResponseEntity<Map<String, Object>> jwks() {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic()).body(tokens.jwks());
    }
}
