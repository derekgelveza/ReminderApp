package com.derekgelvez.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class TutorialDtos {
    private TutorialDtos() {
    }

    /**
     * Category IDs from the iOS CategoryCatalog, plus the user's own categories
     * ("custom-" + UUID, from UserCategory). Anything else is rejected.
     */
    public static final String CATEGORY_PATTERN =
            "^(cars|house|yard|personal|general|health|pets|work|finance|custom-[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12})$";

    /**
     * What the app sends to generate a guide: the task's own fields and nothing else.
     * Mirrors the iOS TaskSnapshot. Content is further sanitized by InputSanitizer.
     */
    public record GenerateRequest(
            @NotBlank @Size(max = 100) String title,
            @NotBlank @Pattern(regexp = CATEGORY_PATTERN) String categoryId,
            @Size(max = 20) List<@NotBlank @Size(max = 60) String> prepItems,
            @Pattern(regexp = "^(diy|professional)$") String completionMode,
            /** true = "Regenerate": skip the tutorial library and write a new guide (counts toward the daily limit). */
            Boolean fresh
    ) {
    }

    /** A user-written or user-edited tutorial. */
    public record SaveRequest(
            @NotBlank @Size(max = 100) String taskTitle,
            @NotBlank @Pattern(regexp = CATEGORY_PATTERN) String categoryId,
            @NotBlank @Size(max = 300) String summary,
            @NotNull @Size(max = 20) List<@NotBlank @Size(max = 300) String> steps,
            @Size(max = 20) List<@NotBlank @Size(max = 60) String> toolsAndSupplies,
            @Size(max = 10) List<@NotBlank @Size(max = 200) String> safetyNotes,
            @Size(max = 10) List<@NotBlank @Pattern(regexp = "^[A-Za-z0-9_-]{11}$") String> videoIds
    ) {
    }

    public record ReportRequest(@NotBlank @Size(max = 500) String reason) {
    }

    public record VideoResponse(String platform, String title, String channel, String url, String videoId) {
    }

    /**
     * status: "pending" (generating on the GPU; poll GET until it changes), "ready", or
     * "failed" with failureCode (AI_DAILY_LIMIT, AI_BUSY, AI_UNAVAILABLE, INTERRUPTED, ERROR).
     */
    public record TutorialResponse(
            String taskId,
            String status,
            String failureCode,
            String taskTitle,
            String categoryId,
            String scope,
            String source,
            String summary,
            List<String> steps,
            List<String> toolsAndSupplies,
            List<String> safetyNotes,
            List<VideoResponse> videos,
            String disclaimer,
            String createdAt,
            String updatedAt
    ) {
    }

    public record TutorialListResponse(List<TutorialResponse> tutorials) {
    }

}
