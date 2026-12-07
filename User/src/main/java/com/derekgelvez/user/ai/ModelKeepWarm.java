package com.derekgelvez.user.ai;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Keeps the local model loaded on the GPU so a new task's tutorial starts generating right
 * away instead of waiting ~10-30 s for the model to load from disk.
 */
@Component
public class ModelKeepWarm {
    private final LocalModelClient model;

    public ModelKeepWarm(LocalModelClient model) {
        this.model = model;
    }

    @Async
    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        model.warmUp();
    }

    @Scheduled(fixedDelay = 20 * 60 * 1000L, initialDelay = 20 * 60 * 1000L)
    public void keepWarm() {
        model.warmUp();
    }
}
