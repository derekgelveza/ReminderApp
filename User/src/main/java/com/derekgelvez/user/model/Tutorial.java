package com.derekgelvez.user.model;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A saved tutorial for one reminder/task. Reminders themselves live on the device
 * (SwiftData); the server stores only the tutorial, keyed by (owner, client task UUID).
 * Every query filters by owner, so one user can never read or overwrite another's rows.
 */
@Entity
@Table(name = "tutorials")
public class Tutorial {
    public enum Source { AI, USER }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "task_id", nullable = false, updatable = false)
    private UUID taskId;

    @Column(name = "task_title", nullable = false, length = 100)
    private String taskTitle;

    @Column(name = "category_id", nullable = false, length = 20)
    private String categoryId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private GuideScope scope;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Source source;

    @Column(nullable = false, length = 300)
    private String summary;

    @Convert(converter = StringListConverter.class)
    @Column(nullable = false)
    private List<String> steps = new ArrayList<>();

    @Convert(converter = StringListConverter.class)
    @Column(name = "tools_and_supplies", nullable = false)
    private List<String> toolsAndSupplies = new ArrayList<>();

    @Convert(converter = StringListConverter.class)
    @Column(name = "safety_notes", nullable = false)
    private List<String> safetyNotes = new ArrayList<>();

    @Convert(converter = VideoListConverter.class)
    @Column(nullable = false)
    private List<VideoLink> videos = new ArrayList<>();

    @Column(name = "video_search_query", length = 100)
    private String videoSearchQuery;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Tutorial() {
    }

    public Tutorial(UUID userId, UUID taskId) {
        this.userId = userId;
        this.taskId = taskId;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public UUID getTaskId() { return taskId; }
    public String getTaskTitle() { return taskTitle; }
    public void setTaskTitle(String taskTitle) { this.taskTitle = taskTitle; }
    public String getCategoryId() { return categoryId; }
    public void setCategoryId(String categoryId) { this.categoryId = categoryId; }
    public GuideScope getScope() { return scope; }
    public void setScope(GuideScope scope) { this.scope = scope; }
    public Source getSource() { return source; }
    public void setSource(Source source) { this.source = source; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public List<String> getSteps() { return steps; }
    public void setSteps(List<String> steps) { this.steps = new ArrayList<>(steps); }
    public List<String> getToolsAndSupplies() { return toolsAndSupplies; }
    public void setToolsAndSupplies(List<String> v) { this.toolsAndSupplies = new ArrayList<>(v); }
    public List<String> getSafetyNotes() { return safetyNotes; }
    public void setSafetyNotes(List<String> v) { this.safetyNotes = new ArrayList<>(v); }
    public List<VideoLink> getVideos() { return videos; }
    public void setVideos(List<VideoLink> v) { this.videos = new ArrayList<>(v); }
    public String getVideoSearchQuery() { return videoSearchQuery; }
    public void setVideoSearchQuery(String q) { this.videoSearchQuery = q; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
