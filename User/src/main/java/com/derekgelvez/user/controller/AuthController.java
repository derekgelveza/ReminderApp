package com.derekgelvez.user.controller;

import com.derekgelvez.user.dto.AuthDtos.EmailRequest;
import com.derekgelvez.user.dto.AuthDtos.LoginRequest;
import com.derekgelvez.user.dto.AuthDtos.MessageResponse;
import com.derekgelvez.user.dto.AuthDtos.RefreshRequest;
import com.derekgelvez.user.dto.AuthDtos.ResetConfirmRequest;
import com.derekgelvez.user.dto.AuthDtos.SignupRequest;
import com.derekgelvez.user.dto.AuthDtos.TokenResponse;
import com.derekgelvez.user.dto.AuthDtos.VerifyRequest;
import com.derekgelvez.user.security.RateLimitService;
import com.derekgelvez.user.service.AuthenticationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * Public endpoints. Each one is rate limited per IP and per email before any work is done.
 * Responses for signup, resend and reset-request are identical whether or not the email
 * has an account.
 */
@RestController
@RequestMapping("/auth")
public class AuthController {
    private static final MessageResponse CHECK_EMAIL =
            new MessageResponse("If that email can receive a code, one is on its way. Check your inbox.");

    private final AuthenticationService auth;
    private final RateLimitService limits;

    public AuthController(AuthenticationService auth, RateLimitService limits) {
        this.auth = auth;
        this.limits = limits;
    }

    @PostMapping("/signup")
    public ResponseEntity<MessageResponse> signup(@Valid @RequestBody SignupRequest body, HttpServletRequest req) {
        limits.auth(req, "signup", body.email(), 5, 3, Duration.ofHours(1));
        auth.signup(body);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(CHECK_EMAIL);
    }

    @PostMapping("/resend-verification")
    public ResponseEntity<MessageResponse> resend(@Valid @RequestBody EmailRequest body, HttpServletRequest req) {
        limits.auth(req, "resend", body.email(), 5, 3, Duration.ofHours(1));
        auth.resendVerification(body.email());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(CHECK_EMAIL);
    }

    @PostMapping("/verify")
    public TokenResponse verify(@Valid @RequestBody VerifyRequest body, HttpServletRequest req) {
        limits.auth(req, "verify", body.email(), 10, 10, Duration.ofMinutes(15));
        return auth.verify(body);
    }

    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest body, HttpServletRequest req) {
        limits.auth(req, "login", body.email(), 10, 10, Duration.ofMinutes(5));
        return auth.login(body);
    }

    @PostMapping("/refresh")
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest body, HttpServletRequest req) {
        limits.auth(req, "refresh", null, 30, 0, Duration.ofMinutes(1));
        return auth.refresh(body.refreshToken());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@Valid @RequestBody RefreshRequest body, HttpServletRequest req) {
        limits.auth(req, "logout", null, 30, 0, Duration.ofMinutes(1));
        auth.logout(body.refreshToken());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/password-reset/request")
    public ResponseEntity<MessageResponse> resetRequest(@Valid @RequestBody EmailRequest body, HttpServletRequest req) {
        limits.auth(req, "reset", body.email(), 5, 3, Duration.ofHours(1));
        auth.requestPasswordReset(body.email());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(CHECK_EMAIL);
    }

    @PostMapping("/password-reset/confirm")
    public ResponseEntity<MessageResponse> resetConfirm(@Valid @RequestBody ResetConfirmRequest body, HttpServletRequest req) {
        limits.auth(req, "reset-confirm", body.email(), 10, 10, Duration.ofMinutes(15));
        auth.confirmPasswordReset(body);
        return ResponseEntity.ok(new MessageResponse("Password updated. Sign in with your new password."));
    }
}
