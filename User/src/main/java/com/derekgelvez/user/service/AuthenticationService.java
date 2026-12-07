package com.derekgelvez.user.service;

import com.derekgelvez.user.ai.InputSanitizer;
import com.derekgelvez.user.dto.AuthDtos.LoginRequest;
import com.derekgelvez.user.dto.AuthDtos.ResetConfirmRequest;
import com.derekgelvez.user.dto.AuthDtos.SignupRequest;
import com.derekgelvez.user.dto.AuthDtos.TokenResponse;
import com.derekgelvez.user.dto.AuthDtos.VerifyRequest;
import com.derekgelvez.user.exception.ApiException;
import com.derekgelvez.user.model.OneTimeCode.Purpose;
import com.derekgelvez.user.model.User;
import com.derekgelvez.user.repository.UserRepository;
import com.derekgelvez.user.security.JwtService;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;

/**
 * Account lifecycle: signup, email verification, login, refresh, logout, password reset.
 *
 * Anti-enumeration: signup and reset-request always return the same response; login
 * returns one generic error and runs bcrypt even for unknown emails so timing matches.
 * Methods use noRollbackFor so failed-attempt counters are saved even when the request
 * is rejected.
 */
@Service
public class AuthenticationService {
    static final int MAX_FAILED_LOGINS = 10;
    static final Duration LOCKOUT = Duration.ofMinutes(15);
    static final String GENERIC_LOGIN_ERROR = "Invalid email or password.";

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final CodeService codes;
    private final EmailService email;
    private final RefreshTokenService refreshTokens;
    private final JwtService jwt;
    /** Hash of a random string, compared against when the email is unknown so timing matches. */
    private final String dummyHash;

    public AuthenticationService(UserRepository users, PasswordEncoder passwordEncoder, CodeService codes,
                                 EmailService email, RefreshTokenService refreshTokens, JwtService jwt) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.codes = codes;
        this.email = email;
        this.refreshTokens = refreshTokens;
        this.jwt = jwt;
        this.dummyHash = passwordEncoder.encode(java.util.UUID.randomUUID().toString());
    }

    public static String normalizeEmail(String raw) {
        String e = InputSanitizer.clean(raw, 254).toLowerCase(Locale.ROOT);
        if (e.isEmpty() || e.contains(" ") || e.indexOf('@') <= 0) {
            throw ApiException.badRequest("INVALID_EMAIL", "Enter a valid email address.");
        }
        return e;
    }

    /**
     * Always answers the same way. For a brand-new email: create an unverified account and send
     * a code. For an existing unverified account: replace the pending password and send a fresh
     * code (verification requires that password, so a squatter can't activate it). For a verified
     * account: do nothing.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public void signup(SignupRequest request) {
        String address = normalizeEmail(request.email());
        PasswordPolicy.check(request.password(), address);
        String displayName = InputSanitizer.clean(request.displayName(), 50);
        if (displayName.isEmpty()) {
            throw ApiException.badRequest("INVALID_NAME", "Enter a display name.");
        }
        String hash = passwordEncoder.encode(request.password());

        Optional<User> existing = users.findByEmail(address);
        if (existing.isPresent() && existing.get().isEnabled()) {
            return;
        }
        User user = existing.orElseGet(() -> new User(address, displayName, hash));
        user.setDisplayName(displayName);
        user.setPasswordHash(hash);
        user = users.save(user);
        codes.issue(user.getId(), Purpose.VERIFY_EMAIL).ifPresent(code -> email.sendVerificationCode(address, code));
    }

    @Transactional(noRollbackFor = ApiException.class)
    public void resendVerification(String rawEmail) {
        String address = normalizeEmail(rawEmail);
        users.findByEmail(address)
                .filter(u -> !u.isEnabled())
                .ifPresent(u -> codes.issue(u.getId(), Purpose.VERIFY_EMAIL)
                        .ifPresent(code -> email.sendVerificationCode(address, code)));
    }

    /** Verifies the email and signs the user in. Needs the code AND the password chosen at signup. */
    @Transactional(noRollbackFor = ApiException.class)
    public TokenResponse verify(VerifyRequest request) {
        ApiException invalid = ApiException.badRequest("INVALID_CODE", "That code is invalid or expired.");
        String address = normalizeEmail(request.email());
        User user = users.findByEmail(address).orElse(null);
        if (user == null || user.isEnabled()) {
            throw invalid;
        }
        if (codes.consume(user.getId(), Purpose.VERIFY_EMAIL, request.code()) != CodeService.Result.OK) {
            throw invalid;
        }
        if (!PasswordPolicy.fitsBcrypt(request.password()) || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw invalid;
        }
        user.setEnabled(true);
        user.setFailedLoginCount(0);
        user.setLockedUntil(null);
        users.save(user);
        return issueTokens(user);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public TokenResponse login(LoginRequest request) {
        String address;
        try {
            address = normalizeEmail(request.email());
        } catch (ApiException e) {
            throw ApiException.unauthorized(GENERIC_LOGIN_ERROR);
        }
        Instant now = Instant.now();
        User user = users.findByEmail(address).orElse(null);
        boolean fits = PasswordPolicy.fitsBcrypt(request.password());

        if (user == null) {
            passwordEncoder.matches(fits ? request.password() : "x", dummyHash);
            throw ApiException.unauthorized(GENERIC_LOGIN_ERROR);
        }
        if (user.isLocked(now)) {
            passwordEncoder.matches(fits ? request.password() : "x", dummyHash);
            throw ApiException.unauthorized(GENERIC_LOGIN_ERROR);
        }
        if (!fits || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            int failures = user.getFailedLoginCount() + 1;
            if (failures >= MAX_FAILED_LOGINS) {
                user.setLockedUntil(now.plus(LOCKOUT));
                failures = 0;
            }
            user.setFailedLoginCount(failures);
            users.save(user);
            throw ApiException.unauthorized(GENERIC_LOGIN_ERROR);
        }
        // Past this point the caller has proven they know the password, so it's safe to be specific.
        if (!user.isEnabled()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "EMAIL_NOT_VERIFIED", "Verify your email to sign in.");
        }
        if (passwordEncoder.upgradeEncoding(user.getPasswordHash())) {
            user.setPasswordHash(passwordEncoder.encode(request.password()));
        }
        user.setFailedLoginCount(0);
        user.setLockedUntil(null);
        users.save(user);
        return issueTokens(user);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public TokenResponse refresh(String refreshToken) {
        RefreshTokenService.Rotation rotation = refreshTokens.rotate(refreshToken)
                .orElseThrow(() -> ApiException.unauthorized("Session expired. Sign in again."));
        User user = users.findById(rotation.userId())
                .filter(User::isEnabled)
                .orElseThrow(() -> ApiException.unauthorized("Session expired. Sign in again."));
        return TokenResponse.bearer(jwt.issue(user.getId(), user.getTokenVersion()), jwt.ttlSeconds(), rotation.newToken());
    }

    @Transactional
    public void logout(String refreshToken) {
        refreshTokens.revokeFamilyOf(refreshToken);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public void requestPasswordReset(String rawEmail) {
        String address = normalizeEmail(rawEmail);
        users.findByEmail(address)
                .filter(User::isEnabled)
                .ifPresent(u -> codes.issue(u.getId(), Purpose.RESET_PASSWORD)
                        .ifPresent(code -> email.sendPasswordResetCode(address, code)));
    }

    /** Resets the password, signs out every device, and clears any lockout. */
    @Transactional(noRollbackFor = ApiException.class)
    public void confirmPasswordReset(ResetConfirmRequest request) {
        ApiException invalid = ApiException.badRequest("INVALID_CODE", "That code is invalid or expired.");
        String address = normalizeEmail(request.email());
        User user = users.findByEmail(address).filter(User::isEnabled).orElseThrow(() -> invalid);
        if (codes.consume(user.getId(), Purpose.RESET_PASSWORD, request.code()) != CodeService.Result.OK) {
            throw invalid;
        }
        PasswordPolicy.check(request.newPassword(), address);
        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        user.bumpTokenVersion();
        user.setFailedLoginCount(0);
        user.setLockedUntil(null);
        users.save(user);
        refreshTokens.revokeAll(user.getId());
    }

    private TokenResponse issueTokens(User user) {
        String refresh = refreshTokens.startFamily(user.getId());
        return TokenResponse.bearer(jwt.issue(user.getId(), user.getTokenVersion()), jwt.ttlSeconds(), refresh);
    }
}
