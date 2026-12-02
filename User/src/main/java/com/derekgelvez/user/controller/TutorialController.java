package com.derekgelvez.user.controller;

import com.derekgelvez.user.dto.TutorialDtos.GenerateRequest;
import com.derekgelvez.user.dto.TutorialDtos.ReportRequest;
import com.derekgelvez.user.dto.TutorialDtos.SaveRequest;
import com.derekgelvez.user.dto.TutorialDtos.TutorialListResponse;
import com.derekgelvez.user.dto.TutorialDtos.TutorialResponse;
import com.derekgelvez.user.security.AuthenticatedUser;
import com.derekgelvez.user.security.RateLimitService;
import com.derekgelvez.user.service.TutorialService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.UUID;

/**
 * Tutorials, addressed by the app's task UUID. The owner always comes from the token.
 * Path variables are typed as UUID, so anything else is rejected before any lookup.
 */
@RestController
@RequestMapping("/api/tutorials")
public class TutorialController {
    private final TutorialService tutorials;
    private final RateLimitService limits;

    public TutorialController(TutorialService tutorials, RateLimitService limits) {
        this.tutorials = tutorials;
        this.limits = limits;
    }

    @GetMapping
    public TutorialListResponse list(@AuthenticationPrincipal AuthenticatedUser me) {
        return new TutorialListResponse(tutorials.list(me.id()));
    }

    @GetMapping("/{taskId}")
    public TutorialResponse get(@AuthenticationPrincipal AuthenticatedUser me, @PathVariable UUID taskId) {
        return tutorials.get(me.id(), taskId);
    }

    @PutMapping("/{taskId}")
    public TutorialResponse save(@AuthenticationPrincipal AuthenticatedUser me, @PathVariable UUID taskId,
                                 @Valid @RequestBody SaveRequest body) {
        limits.user("tutorial-save", me.id(), 60, Duration.ofMinutes(1));
        return tutorials.save(me.id(), taskId, body);
    }

    @DeleteMapping("/{taskId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthenticatedUser me, @PathVariable UUID taskId) {
        tutorials.delete(me.id(), taskId);
        return ResponseEntity.noContent().build();
    }

    /** Ask the AI for a guide (steps + videos) for this task and save it. Requires AI consent. */
    @PostMapping("/{taskId}/generate")
    public TutorialResponse generate(@AuthenticationPrincipal AuthenticatedUser me, @PathVariable UUID taskId,
                                     @Valid @RequestBody GenerateRequest body) {
        limits.user("ai-generate", me.id(), 5, Duration.ofMinutes(1));
        return tutorials.generate(me.id(), taskId, body);
    }

    @PostMapping("/{taskId}/report")
    public ResponseEntity<Void> report(@AuthenticationPrincipal AuthenticatedUser me, @PathVariable UUID taskId,
                                       @Valid @RequestBody ReportRequest body) {
        tutorials.report(me.id(), taskId, body.reason());
        return ResponseEntity.noContent().build();
    }
}
