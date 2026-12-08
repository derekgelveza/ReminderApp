package com.derekgelvez.user.model;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.List;

/**
 * The tutorial library: every validated guide ever generated, keyed by a hash of
 * (normalized title, category, completion mode). The server keeps all of them; each phone
 * only downloads the ones for its own tasks. Only exact matches are served, so a user only
 * ever receives a guide for text they typed themselves. Guide text is permanent; the video
 * list is cleared after 30 days (YouTube API retention) and re-fetched on next use.
 */
@Entity
@Table(name = "ai_guide_cache")
public class AiGuideCache {
    @Id
    @Column(name = "cache_key", length = 64)
    private String cacheKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private GuideScope scope;

    @Column(nullable = false, length = 300)
    private String summary;

    @Convert(converter = StringListConverter.class)
    @Column(nullable = false)
    private List<String> steps;

    @Convert(converter = StringListConverter.class)
    @Column(name = "tools_and_supplies", nullable = false)
    private List<String> toolsAndSupplies;

    @Convert(converter = StringListConverter.class)
    @Column(name = "safety_notes", nullable = false)
    private List<String> safetyNotes;

    @Convert(converter = VideoListConverter.class)
    @Column(nullable = false)
    private List<VideoLink> videos;

    @Column(name = "video_search_query", length = 100)
    private String videoSearchQuery;

    /** When the video list goes stale (YouTube API data may be kept 30 days). Guide text never expires. */
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "hit_count", nullable = false)
    private int hitCount;

    protected AiGuideCache() {
    }

    public AiGuideCache(String cacheKey, GuideScope scope, String summary, List<String> steps,
                        List<String> toolsAndSupplies, List<String> safetyNotes, List<VideoLink> videos,
                        String videoSearchQuery, Instant expiresAt) {
        this.cacheKey = cacheKey;
        this.scope = scope;
        this.summary = summary;
        this.steps = steps;
        this.toolsAndSupplies = toolsAndSupplies;
        this.safetyNotes = safetyNotes;
        this.videos = videos;
        this.videoSearchQuery = videoSearchQuery;
        this.expiresAt = expiresAt;
    }

    public String getCacheKey() { return cacheKey; }
    public GuideScope getScope() { return scope; }
    public String getSummary() { return summary; }
    public List<String> getSteps() { return steps; }
    public List<String> getToolsAndSupplies() { return toolsAndSupplies; }
    public List<String> getSafetyNotes() { return safetyNotes; }
    public List<VideoLink> getVideos() { return videos; }
    public String getVideoSearchQuery() { return videoSearchQuery; }
    public Instant getExpiresAt() { return expiresAt; }
    public int getHitCount() { return hitCount; }

    public void recordHit() {
        hitCount++;
    }

    public void refreshVideos(List<VideoLink> fresh, Instant newExpiry) {
        this.videos = fresh;
        this.expiresAt = newExpiry;
    }
}
