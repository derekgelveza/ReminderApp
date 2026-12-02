package com.derekgelvez.user.service;

import com.derekgelvez.user.exception.ApiException;
import com.derekgelvez.user.model.User;
import com.derekgelvez.user.model.dto.LoginUserDto;
import com.derekgelvez.user.model.dto.RegisterUserDto;
import com.derekgelvez.user.model.dto.VerifyUserDto;
import com.derekgelvez.user.repository.UserRepository;
import com.derekgelvez.user.response.LoginResponse;
import jakarta.mail.MessagingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Optional;

@Service
public class AuthenticationService {
    private static final Logger logger = LoggerFactory.getLogger(AuthenticationService.class);
    private static final int VERIFICATION_CODE_BOUND = 1_000_000;
    private static final int VERIFICATION_CODE_EXPIRATION_MINUTES = 15;
    static final int MAX_FAILED_LOGIN_ATTEMPTS = 5;
    static final int LOCKOUT_MINUTES = 15;
    static final int MAX_VERIFICATION_ATTEMPTS = 5;

    // One message for unknown email, wrong password and locked account, so login can't be used to find accounts.
    public static final String INVALID_CREDENTIALS = "Invalid email or password";
    public static final String INVALID_VERIFICATION = "Invalid or expired verification code";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;
    private final JwtService jwtService;
    private final boolean verificationEmailEnabled;
    private final SecureRandom secureRandom = new SecureRandom();
    // Checked against when the email is unknown, so those requests take as long as real password checks.
    private final String dummyPasswordHash;

    public AuthenticationService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            EmailService emailService,
            JwtService jwtService,
            @Value("${app.email.verification-enabled:true}") boolean verificationEmailEnabled
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.emailService = emailService;
        this.jwtService = jwtService;
        this.verificationEmailEnabled = verificationEmailEnabled;
        this.dummyPasswordHash = passwordEncoder.encode("timing-equalizer-not-a-real-password");
    }

    @Transactional
    public void signup(RegisterUserDto input) {
        if (isBlank(input.getUsername()) || isBlank(input.getEmail()) || isBlank(input.getPassword())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Username, email and password are required");
        }
        if (userRepository.findByEmail(input.getEmail()).isPresent()) {
            // Respond exactly as for a new signup so this endpoint can't reveal which emails are registered.
            logger.info("Signup attempted with an email that is already registered");
            return;
        }
        if (userRepository.findByUsername(input.getUsername()).isPresent()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "That username is taken");
        }

        User user = new User(
                input.getUsername(),
                input.getEmail(),
                passwordEncoder.encode(input.getPassword())
        );
        issueVerificationCode(user);
        user.setEnabled(false);

        userRepository.save(user);
        sendVerificationEmail(user);
    }

    // Not @Transactional: failed-attempt counters must be saved even though the request then fails.
    public LoginResponse authenticate(LoginUserDto input) {
        if (isBlank(input.getEmail()) || isBlank(input.getPassword())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Email and password are required");
        }

        Optional<User> found = userRepository.findByEmail(input.getEmail());
        if (found.isEmpty()) {
            passwordEncoder.matches(input.getPassword(), dummyPasswordHash);
            throw invalidCredentials();
        }

        User user = found.get();
        boolean passwordMatches = passwordEncoder.matches(input.getPassword(), user.getPassword());

        if (isLocked(user)) {
            throw invalidCredentials();
        }
        if (!passwordMatches) {
            recordFailedLogin(user);
            throw invalidCredentials();
        }
        // Only reveal verification status to someone who has proven they know the password.
        if (!user.isEnabled()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Account is not verified");
        }

        if (user.getFailedLoginAttempts() != 0 || user.getLockedUntil() != null) {
            user.setFailedLoginAttempts(0);
            user.setLockedUntil(null);
            userRepository.save(user);
        }

        String token = jwtService.generateToken(user.getEmail(), user);
        return new LoginResponse(token, jwtService.getExpirationTime());
    }

    // Not @Transactional: a wrong guess must be counted even though the request then fails.
    public void verifyUser(VerifyUserDto input) {
        User user = Optional.ofNullable(input.getEmail())
                .flatMap(userRepository::findByEmail)
                .orElseThrow(this::invalidVerification);

        if (user.isEnabled()
                || user.getVerificationCode() == null
                || user.getVerificationCodeExpiresAt() == null
                || user.getVerificationCodeExpiresAt().isBefore(LocalDateTime.now())) {
            throw invalidVerification();
        }

        if (!codesMatch(user.getVerificationCode(), input.getVerificationCode())) {
            int attempts = user.getVerificationAttempts() + 1;
            if (attempts >= MAX_VERIFICATION_ATTEMPTS) {
                // Too many guesses: burn the code. The user must request a new one.
                user.setVerificationCode(null);
                user.setVerificationCodeExpiresAt(null);
                attempts = 0;
            }
            user.setVerificationAttempts(attempts);
            userRepository.save(user);
            throw invalidVerification();
        }

        user.setEnabled(true);
        user.setVerificationCode(null);
        user.setVerificationCodeExpiresAt(null);
        user.setVerificationAttempts(0);
        userRepository.save(user);
    }

    /** Silently does nothing for unknown or already-verified emails, so it can't reveal which accounts exist. */
    @Transactional
    public void resendVerificationCode(String email) {
        if (isBlank(email)) {
            return;
        }
        Optional<User> found = userRepository.findByEmail(email);
        if (found.isEmpty() || found.get().isEnabled()) {
            return;
        }

        User user = found.get();
        issueVerificationCode(user);
        userRepository.save(user);
        sendVerificationEmail(user);
    }

    private void recordFailedLogin(User user) {
        int attempts = user.getFailedLoginAttempts() + 1;
        if (attempts >= MAX_FAILED_LOGIN_ATTEMPTS) {
            user.setLockedUntil(LocalDateTime.now().plusMinutes(LOCKOUT_MINUTES));
            attempts = 0;
            logger.warn("Account locked for {} minutes after repeated failed logins", LOCKOUT_MINUTES);
        }
        user.setFailedLoginAttempts(attempts);
        userRepository.save(user);
    }

    private boolean isLocked(User user) {
        return user.getLockedUntil() != null && user.getLockedUntil().isAfter(LocalDateTime.now());
    }

    private void issueVerificationCode(User user) {
        user.setVerificationCode(generateVerificationCode());
        user.setVerificationCodeExpiresAt(
                LocalDateTime.now().plusMinutes(VERIFICATION_CODE_EXPIRATION_MINUTES)
        );
        user.setVerificationAttempts(0);
    }

    private void sendVerificationEmail(User user) {
        if (!verificationEmailEnabled) {
            logger.info("Local development verification code for {}: {}", user.getEmail(), user.getVerificationCode());
            return;
        }

        String htmlMessage = "<html><body>"
                + "<h2>Welcome to our app!</h2>"
                + "<p>Enter this verification code in the app:</p>"
                + "<p><strong>" + user.getVerificationCode() + "</strong></p>"
                + "</body></html>";

        try {
            emailService.sendVerificationEmail(
                    user.getEmail(),
                    "Account Verification",
                    htmlMessage
            );
        } catch (MessagingException exception) {
            logger.error("Unable to send verification email", exception);
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Unable to send the verification email. Try again later.");
        }
    }

    private static boolean codesMatch(String expected, String provided) {
        if (provided == null) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                provided.getBytes(StandardCharsets.UTF_8)
        );
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS);
    }

    private ApiException invalidVerification() {
        return new ApiException(HttpStatus.BAD_REQUEST, INVALID_VERIFICATION);
    }

    private String generateVerificationCode() {
        return String.format("%06d", secureRandom.nextInt(VERIFICATION_CODE_BOUND));
    }
}
