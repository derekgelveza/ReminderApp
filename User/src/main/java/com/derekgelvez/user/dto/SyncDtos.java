package com.derekgelvez.user.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * POST /api/sync. The phone sends what changed locally since its last sync and gets back
 * what changed on the server since its cursor. Timestamps are ISO-8601 strings.
 */
public final class SyncDtos {
    private SyncDtos() {
    }

    public static final String CUSTOM_CATEGORY_PATTERN =
            "^custom-[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}$";

    /** Mirrors the phone's TaskItem. */
    public record TaskDto(
            @NotNull UUID id,
            @NotBlank @Size(max = 200) String title,
            @NotBlank @Pattern(regexp = TutorialDtos.CATEGORY_PATTERN) String categoryId,
            @NotBlank @Size(max = 40) String dueDate,
            @Size(max = 10) List<@NotNull @Min(-1) @Max(525_600) Integer> reminderOffsetsMinutes,
            @Size(max = 30) List<@NotBlank @Size(max = 100) String> prepItems,
            @Pattern(regexp = "^(diy|professional)$") String completionMode,
            @Pattern(regexp = "^(never|daily|weekly|monthly|yearly)$") String recurrence,
            @Pattern(regexp = "^(high|medium|low)$") String priority,
            Boolean prepReminderEnabled,
            Boolean alarmEnabled,
            Boolean liveActivityEnabled,
            Boolean completed,
            @Size(max = 40) String createdAt,
            @NotBlank @Size(max = 40) String updatedAt
    ) {
    }

    public record CategoryDto(
            @NotBlank @Pattern(regexp = CUSTOM_CATEGORY_PATTERN) String id,
            @NotBlank @Size(max = 50) String name,
            @NotBlank @Size(max = 40) String updatedAt
    ) {
    }

    public record SyncRequest(
            @Size(max = 40) String cursor,
            @Size(max = 300) List<@Valid @NotNull TaskDto> tasks,
            @Size(max = 300) List<@NotNull UUID> deletedTaskIds,
            @Size(max = 100) List<@Valid @NotNull CategoryDto> categories,
            @Size(max = 100) List<@NotNull @Pattern(regexp = CUSTOM_CATEGORY_PATTERN) String> deletedCategoryIds
    ) {
    }

    /** Tutorial state for one of the user's tasks; the phone fetches READY ones it doesn't have. */
    public record TutorialState(String taskId, String status, String updatedAt) {
    }

    public record SyncResponse(
            String cursor,
            List<TaskDto> tasks,
            List<UUID> deletedTaskIds,
            List<CategoryDto> categories,
            List<String> deletedCategoryIds,
            List<TutorialState> tutorials
    ) {
    }
}
