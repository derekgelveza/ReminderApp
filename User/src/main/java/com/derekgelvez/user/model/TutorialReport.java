package com.derekgelvez.user.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** "Report this guide" from the app (App Store 1.2 / 1.4). Reviewed manually in the Supabase dashboard. */
@Entity
@Table(name = "tutorial_reports")
public class TutorialReport {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "tutorial_id", nullable = false)
    private UUID tutorialId;

    @Column(nullable = false, length = 500)
    private String reason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected TutorialReport() {
    }

    public TutorialReport(UUID userId, UUID tutorialId, String reason) {
        this.userId = userId;
        this.tutorialId = tutorialId;
        this.reason = reason;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
}
