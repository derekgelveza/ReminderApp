package com.derekgelvez.user.controller;

import com.derekgelvez.user.dto.UserDtos.ChangePasswordRequest;
import com.derekgelvez.user.dto.UserDtos.PasswordConfirmation;
import com.derekgelvez.user.dto.UserDtos.UpdateProfileRequest;
import com.derekgelvez.user.dto.UserDtos.UserResponse;
import com.derekgelvez.user.security.AuthenticatedUser;
import com.derekgelvez.user.security.RateLimitService;
import com.derekgelvez.user.service.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * The signed-in user's own account. The old GET /users/ (list every user) is gone:
 * nothing here can address another user.
 */
@RestController
@RequestMapping("/users/me")
public class UserController {
    public record ConsentRequest(@NotNull Boolean consent) {
    }

    private final UserService users;
    private final RateLimitService limits;

    public UserController(UserService users, RateLimitService limits) {
        this.users = users;
        this.limits = limits;
    }

    @GetMapping
    public UserResponse me(@AuthenticationPrincipal AuthenticatedUser me) {
        return users.me(me.id());
    }

    @PatchMapping
    public UserResponse update(@AuthenticationPrincipal AuthenticatedUser me, @Valid @RequestBody UpdateProfileRequest body) {
        return users.updateDisplayName(me.id(), body.displayName());
    }

    /** App Store 5.1.2(i): record explicit opt-in before any task text goes to the AI provider. */
    @PutMapping("/ai-consent")
    public UserResponse consent(@AuthenticationPrincipal AuthenticatedUser me, @Valid @RequestBody ConsentRequest body) {
        return users.setAiConsent(me.id(), body.consent());
    }

    @PostMapping("/password")
    public ResponseEntity<Void> changePassword(@AuthenticationPrincipal AuthenticatedUser me,
                                               @Valid @RequestBody ChangePasswordRequest body) {
        limits.user("password", me.id(), 5, Duration.ofMinutes(15));
        users.changePassword(me.id(), body.currentPassword(), body.newPassword());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/logout-all")
    public ResponseEntity<Void> logoutAll(@AuthenticationPrincipal AuthenticatedUser me) {
        users.logoutEverywhere(me.id());
        return ResponseEntity.noContent().build();
    }

    /** Permanent account deletion (App Store 5.1.1(v)). Body: {"password": "..."}. */
    @DeleteMapping
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthenticatedUser me,
                                       @Valid @RequestBody PasswordConfirmation body) {
        limits.user("delete", me.id(), 5, Duration.ofMinutes(15));
        users.deleteAccount(me.id(), body.password());
        return ResponseEntity.noContent().build();
    }
}
