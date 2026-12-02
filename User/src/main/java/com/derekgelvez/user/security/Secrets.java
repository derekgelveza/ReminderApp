package com.derekgelvez.user.security;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/** Small, dependency-free crypto helpers. */
public final class Secrets {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder URL = Base64.getUrlEncoder().withoutPadding();

    private Secrets() {
    }

    /** 256-bit random opaque token, URL-safe. Used for refresh tokens. */
    public static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return URL.encodeToString(bytes);
    }

    /** Six-digit numeric code, uniformly distributed. */
    public static String randomSixDigitCode() {
        return String.format("%06d", RANDOM.nextInt(1_000_000));
    }

    /** SHA-256, URL-safe base64. Used to store refresh tokens (high-entropy, so no salt needed). */
    public static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return URL.encodeToString(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * HMAC-SHA256 with a server-side pepper. Six-digit codes have little entropy, so a plain
     * hash could be reversed offline from a leaked database; the pepper (kept outside the DB)
     * prevents that.
     */
    public static String hmac(byte[] key, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return URL.encodeToString(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Constant-time comparison so response timing doesn't reveal how much of a secret matched. */
    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    /** Decodes a base64 secret and enforces a minimum length, failing startup otherwise. */
    public static byte[] decodeKey(String base64, String name, int minBytes) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalStateException(name + " is not set");
        }
        byte[] key;
        try {
            key = Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(name + " must be base64", e);
        }
        if (key.length < minBytes) {
            throw new IllegalStateException(name + " must decode to at least " + minBytes + " bytes");
        }
        return key;
    }
}
