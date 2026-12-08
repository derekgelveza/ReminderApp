package com.derekgelvez.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class UserDtos {
    private UserDtos() {
    }

    /** The only user fields ever returned. No password hash, codes, counters or other users. */
    public record UserResponse(String id, String email, String displayName, boolean aiConsent, String aiConsentAt,
                               int aiGuidesUsedToday, int aiGuidesDailyLimit, String createdAt) {
    }

    public record PasswordConfirmation(@NotBlank @Size(max = 72) String password) {
    }

    public record ChangePasswordRequest(
            @NotBlank @Size(max = 72) String currentPassword,
            @NotBlank @Size(min = 10, max = 72) String newPassword
    ) {
    }

    public record UpdateProfileRequest(@NotBlank @Size(min = 1, max = 50) String displayName) {
    }
}
