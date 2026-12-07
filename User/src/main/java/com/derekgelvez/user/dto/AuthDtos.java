package com.derekgelvez.user.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Request/response bodies for /auth. Bean Validation rejects malformed input before it
 * reaches any service. Password length is capped at 72 because bcrypt ignores bytes past
 * that; the service also checks the UTF-8 byte length.
 */
public final class AuthDtos {
    private AuthDtos() {
    }

    public static final String CODE_PATTERN = "^[0-9]{6}$";

    public record SignupRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 10, max = 72) String password,
            @NotBlank @Size(min = 1, max = 50) String displayName
    ) {
    }

    public record LoginRequest(
            @NotBlank @Size(max = 254) String email,
            @NotBlank @Size(max = 72) String password
    ) {
    }

    /** The password is required so a squatter who pre-registered someone's email can never activate it. */
    public record VerifyRequest(
            @NotBlank @Size(max = 254) String email,
            @NotBlank @Pattern(regexp = CODE_PATTERN) String code,
            @NotBlank @Size(max = 72) String password
    ) {
    }

    public record EmailRequest(@NotBlank @Email @Size(max = 254) String email) {
    }

    public record ResetConfirmRequest(
            @NotBlank @Size(max = 254) String email,
            @NotBlank @Pattern(regexp = CODE_PATTERN) String code,
            @NotBlank @Size(min = 10, max = 72) String newPassword
    ) {
    }

    public record RefreshRequest(@NotNull @Size(min = 20, max = 100) String refreshToken) {
    }

    public record TokenResponse(String accessToken, long expiresIn, String refreshToken, String tokenType) {
        public static TokenResponse bearer(String access, long expiresIn, String refresh) {
            return new TokenResponse(access, expiresIn, refresh, "Bearer");
        }
    }

    public record MessageResponse(String message) {
    }
}
