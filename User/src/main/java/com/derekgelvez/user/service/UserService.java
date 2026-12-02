package com.derekgelvez.user.service;

import com.derekgelvez.user.ai.InputSanitizer;
import com.derekgelvez.user.config.AppProperties;
import com.derekgelvez.user.dto.UserDtos.UserResponse;
import com.derekgelvez.user.exception.ApiException;
import com.derekgelvez.user.model.User;
import com.derekgelvez.user.repository.AiUsageRepository;
import com.derekgelvez.user.repository.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** Operations on the signed-in user's own account. There is no way to read or change anyone else's. */
@Service
public class UserService {
    private final UserRepository users;
    private final AiUsageRepository aiUsage;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenService refreshTokens;
    private final int aiDailyLimit;

    public UserService(UserRepository users, AiUsageRepository aiUsage, PasswordEncoder passwordEncoder,
                       RefreshTokenService refreshTokens, AppProperties properties) {
        this.users = users;
        this.aiUsage = aiUsage;
        this.passwordEncoder = passwordEncoder;
        this.refreshTokens = refreshTokens;
        this.aiDailyLimit = properties.ai().perUserDailyLimit();
    }

    @Transactional(readOnly = true)
    public UserResponse me(UUID userId) {
        return toResponse(load(userId));
    }

    @Transactional
    public UserResponse updateDisplayName(UUID userId, String displayName) {
        User user = load(userId);
        String clean = InputSanitizer.clean(displayName, 50);
        if (clean.isEmpty()) {
            throw ApiException.badRequest("INVALID_NAME", "Enter a display name.");
        }
        user.setDisplayName(clean);
        return toResponse(users.save(user));
    }

    @Transactional
    public UserResponse setAiConsent(UUID userId, boolean consent) {
        User user = load(userId);
        user.setAiConsentAt(consent ? Instant.now() : null);
        return toResponse(users.save(user));
    }

    /** Changes the password and signs out every session (all access and refresh tokens die). */
    @Transactional
    public void changePassword(UUID userId, String currentPassword, String newPassword) {
        User user = load(userId);
        requirePassword(user, currentPassword);
        PasswordPolicy.check(newPassword, user.getEmail());
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.bumpTokenVersion();
        users.save(user);
        refreshTokens.revokeAll(userId);
    }

    @Transactional
    public void logoutEverywhere(UUID userId) {
        User user = load(userId);
        user.bumpTokenVersion();
        users.save(user);
        refreshTokens.revokeAll(userId);
    }

    /**
     * Permanently deletes the account and all its data (App Store 5.1.1(v)). Requires the
     * password so a stolen access token alone can't destroy the account. Database foreign
     * keys cascade to tutorials, reports, codes, refresh tokens and AI usage rows.
     */
    @Transactional
    public void deleteAccount(UUID userId, String password) {
        User user = load(userId);
        requirePassword(user, password);
        users.hardDelete(user.getId());
    }

    private void requirePassword(User user, String password) {
        if (!PasswordPolicy.fitsBcrypt(password) || !passwordEncoder.matches(password, user.getPasswordHash())) {
            throw ApiException.forbidden("WRONG_PASSWORD", "Password is incorrect.");
        }
    }

    private User load(UUID userId) {
        return users.findById(userId).orElseThrow(() -> ApiException.unauthorized("Sign in again."));
    }

    private UserResponse toResponse(User u) {
        int used = aiUsage.usedToday(u.getId(), LocalDate.now(ZoneOffset.UTC));
        return new UserResponse(
                u.getId().toString(),
                u.getEmail(),
                u.getDisplayName(),
                u.getAiConsentAt() != null,
                iso(u.getAiConsentAt()),
                used,
                aiDailyLimit,
                iso(u.getCreatedAt()));
    }

    /** ISO-8601 with whole seconds, which Swift's .iso8601 decoder accepts. */
    public static String iso(Instant instant) {
        return instant == null ? null : instant.truncatedTo(ChronoUnit.SECONDS).toString();
    }
}
