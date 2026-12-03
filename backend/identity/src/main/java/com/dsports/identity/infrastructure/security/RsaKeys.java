package com.dsports.identity.infrastructure.security;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

/** Reads the RSA signing key from a PKCS#8 PEM held in the environment (never in the repository). A newline written as the two characters backslash-n is accepted, as secret stores often flatten it. */
public final class RsaKeys {

    private RsaKeys() {
    }

    public static PrivateKey privateKeyFromPem(String pem) {
        if (pem == null || pem.isBlank()) {
            throw new IllegalStateException("app.jwt.algorithm=RS256 needs the private key in JWT_PRIVATE_KEY_PEM (PKCS#8 PEM). An unset key is never replaced by a generated one: every instance must sign with the same key.");
        }
        var body = pem.replace("\\n", "\n").replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "").replaceAll("\\s", "");
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(body)));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("JWT_PRIVATE_KEY_PEM is not a valid PKCS#8 RSA private key", e);
        }
    }
}
