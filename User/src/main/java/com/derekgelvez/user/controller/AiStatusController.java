package com.derekgelvez.user.controller;

import com.derekgelvez.user.ai.LocalModelClient;
import com.derekgelvez.user.service.TutorialService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Lets the app show whether AI guides are working right now. Authenticated; reveals no config. */
@RestController
public class AiStatusController {
    public record AiStatus(boolean available, int queued) {
    }

    private final LocalModelClient model;
    private final TutorialService tutorials;

    public AiStatusController(LocalModelClient model, TutorialService tutorials) {
        this.model = model;
        this.tutorials = tutorials;
    }

    @GetMapping("/api/ai/status")
    public AiStatus status() {
        return new AiStatus(model.reachable(), tutorials.queueDepth());
    }
}
