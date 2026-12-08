package com.derekgelvez.user.controller;

import com.derekgelvez.user.dto.SyncDtos.SyncRequest;
import com.derekgelvez.user.dto.SyncDtos.SyncResponse;
import com.derekgelvez.user.security.AuthenticatedUser;
import com.derekgelvez.user.security.RateLimitService;
import com.derekgelvez.user.service.SyncService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/** Two-way sync of reminders and custom categories. See SyncService for the rules. */
@RestController
public class SyncController {
    private final SyncService sync;
    private final RateLimitService limits;

    public SyncController(SyncService sync, RateLimitService limits) {
        this.sync = sync;
        this.limits = limits;
    }

    @PostMapping("/api/sync")
    public SyncResponse sync(@AuthenticationPrincipal AuthenticatedUser me, @Valid @RequestBody SyncRequest body) {
        limits.user("sync", me.id(), 60, Duration.ofMinutes(1));
        return sync.sync(me.id(), body);
    }
}
