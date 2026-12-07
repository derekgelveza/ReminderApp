package com.derekgelvez.user.service;

import com.derekgelvez.user.exception.ApiException;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/** Length-based policy (NIST 800-63B style) plus a short blocklist of the most common passwords. */
public final class PasswordPolicy {
    public static final int MIN_CHARS = 10;
    /** bcrypt only uses the first 72 bytes, so longer input would silently be truncated. */
    public static final int MAX_BYTES = 72;

    private static final Set<String> COMMON = Set.of(
            "1234567890", "12345678910", "0123456789", "password12", "password123", "password1!",
            "qwertyuiop", "1q2w3e4r5t", "iloveyou12", "letmein123", "welcome123", "abc1234567",
            "qwerty1234", "admin12345", "passw0rd12", "football12", "baseball12", "1111111111",
            "aaaaaaaaaa", "headsup123", "reminder12");

    private PasswordPolicy() {
    }

    public static void check(String password, String email) {
        if (password == null || password.length() < MIN_CHARS) {
            throw ApiException.badRequest("WEAK_PASSWORD", "Password must be at least " + MIN_CHARS + " characters.");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw ApiException.badRequest("WEAK_PASSWORD", "Password is too long.");
        }
        String lower = password.toLowerCase(Locale.ROOT);
        if (COMMON.contains(lower) || (email != null && lower.contains(email.toLowerCase(Locale.ROOT).split("@")[0]) && email.split("@")[0].length() >= 4)) {
            throw ApiException.badRequest("WEAK_PASSWORD", "Choose a less common password.");
        }
    }

    /** Fits in bcrypt; used before comparing so over-long input fails fast instead of erroring. */
    public static boolean fitsBcrypt(String password) {
        return password != null && password.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES;
    }
}
