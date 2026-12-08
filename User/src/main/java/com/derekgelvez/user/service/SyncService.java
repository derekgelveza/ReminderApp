package com.derekgelvez.user.service;

import com.derekgelvez.user.ai.InputSanitizer;
import com.derekgelvez.user.dto.SyncDtos.CategoryDto;
import com.derekgelvez.user.dto.SyncDtos.SyncRequest;
import com.derekgelvez.user.dto.SyncDtos.SyncResponse;
import com.derekgelvez.user.dto.SyncDtos.TaskDto;
import com.derekgelvez.user.dto.SyncDtos.TutorialState;
import com.derekgelvez.user.exception.ApiException;
import com.derekgelvez.user.model.SyncedTask;
import com.derekgelvez.user.model.Tutorial;
import com.derekgelvez.user.model.UserCategoryRow;
import com.derekgelvez.user.repository.SyncedTaskRepository;
import com.derekgelvez.user.repository.TutorialRepository;
import com.derekgelvez.user.repository.UserCategoryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Two-way sync of the phone's reminders and custom categories with the server copy.
 *
 * Conflict rule: last write wins per task, by the phone's own edit time (updatedAt), with
 * deletions as tombstones that beat any older edit. Edit times more than 5 minutes in the
 * future (a wrong phone clock) are clamped to now so one device can't win forever.
 *
 * Cursor: the server time at the start of the request, minus a 5-second overlap so rows
 * committed by a concurrent request are never missed. The phone applies results
 * idempotently, so the overlap only costs a few duplicate rows.
 *
 * Every read and write is scoped to the authenticated user's id.
 */
@Service
public class SyncService {
    static final int MAX_TASKS_PER_USER = 2000;
    static final int MAX_CATEGORIES_PER_USER = 100;
    static final Duration CLOCK_SKEW = Duration.ofMinutes(5);
    static final Duration CURSOR_OVERLAP = Duration.ofSeconds(5);

    private final SyncedTaskRepository tasks;
    private final UserCategoryRepository categories;
    private final TutorialRepository tutorials;
    private final TutorialService tutorialService;
    private final TransactionTemplate tx;

    public SyncService(SyncedTaskRepository tasks, UserCategoryRepository categories, TutorialRepository tutorials,
                       TutorialService tutorialService, TransactionTemplate tx) {
        this.tasks = tasks;
        this.categories = categories;
        this.tutorials = tutorials;
        this.tutorialService = tutorialService;
        this.tx = tx;
    }

    private record Outcome(SyncResponse response, List<SyncedTask> needTutorial) {
    }

    public SyncResponse sync(UUID userId, SyncRequest request) {
        Outcome outcome = tx.execute(s -> apply(userId, request));
        // Outside the transaction: start tutorials for new or renamed tasks (returns immediately).
        for (SyncedTask t : outcome.needTutorial()) {
            tutorialService.requestForSyncedTask(userId, t);
        }
        return outcome.response();
    }

    private Outcome apply(UUID userId, SyncRequest request) {
        Instant now = Instant.now();
        Instant since = parseCursor(request.cursor());
        List<SyncedTask> needTutorial = new ArrayList<>();

        // ---- incoming tasks ----
        List<TaskDto> incoming = request.tasks() == null ? List.of() : request.tasks();
        Map<UUID, SyncedTask> existing = new HashMap<>();
        if (!incoming.isEmpty()) {
            for (SyncedTask t : tasks.findByUserIdAndTaskIdIn(userId, incoming.stream().map(TaskDto::id).toList())) {
                existing.put(t.getTaskId(), t);
            }
        }
        long active = tasks.countByUserIdAndDeletedAtIsNull(userId);
        for (TaskDto dto : incoming) {
            Instant edited = clamp(parseInstant(dto.updatedAt(), "updatedAt"), now);
            SyncedTask row = existing.get(dto.id());
            boolean isNew = row == null;
            if (isNew) {
                if (active >= MAX_TASKS_PER_USER) {
                    throw ApiException.badRequest("TASK_LIMIT", "You've reached the maximum number of reminders.");
                }
                row = new SyncedTask(userId, dto.id());
                active++;
            } else {
                Instant serverEdit = row.getDeletedAt() != null ? row.getDeletedAt() : row.getClientUpdatedAt();
                if (!edited.isAfter(serverEdit)) {
                    continue; // the server copy (or its deletion) is as new or newer
                }
                if (row.getDeletedAt() != null) {
                    active++;
                }
            }
            String oldTitle = row.getTitle();
            copy(dto, row, edited);
            row.setDeletedAt(null);
            row.setServerUpdatedAt(now);
            SyncedTask saved = tasks.save(row);
            if (!saved.isCompleted() && (isNew || oldTitle == null || !oldTitle.equals(saved.getTitle()))) {
                needTutorial.add(saved);
            }
        }

        // ---- incoming deletions ----
        List<UUID> deleted = request.deletedTaskIds() == null ? List.of() : request.deletedTaskIds();
        if (!deleted.isEmpty()) {
            for (SyncedTask row : tasks.findByUserIdAndTaskIdIn(userId, deleted)) {
                if (row.getDeletedAt() == null) {
                    row.setDeletedAt(now);
                    row.setServerUpdatedAt(now);
                    tasks.save(row);
                }
                // The user's copy of the tutorial goes with the task; the shared library keeps the guide.
                tutorials.deleteByUserIdAndTaskId(userId, row.getTaskId());
            }
        }

        // ---- incoming categories ----
        long activeCategories = categories.countByUserIdAndDeletedAtIsNull(userId);
        for (CategoryDto dto : request.categories() == null ? List.<CategoryDto>of() : request.categories()) {
            Instant edited = clamp(parseInstant(dto.updatedAt(), "updatedAt"), now);
            UserCategoryRow row = categories.findByUserIdAndCategoryId(userId, dto.id()).orElse(null);
            if (row == null) {
                if (activeCategories >= MAX_CATEGORIES_PER_USER) {
                    throw ApiException.badRequest("CATEGORY_LIMIT", "You've reached the maximum number of categories.");
                }
                row = new UserCategoryRow(userId, dto.id());
                activeCategories++;
            } else {
                Instant serverEdit = row.getDeletedAt() != null ? row.getDeletedAt() : row.getClientUpdatedAt();
                if (!edited.isAfter(serverEdit)) {
                    continue;
                }
            }
            String name = InputSanitizer.clean(dto.name(), 50);
            row.setName(name.isEmpty() ? "Untitled" : name);
            row.setClientUpdatedAt(edited);
            row.setDeletedAt(null);
            row.setServerUpdatedAt(now);
            categories.save(row);
        }
        for (String id : request.deletedCategoryIds() == null ? List.<String>of() : request.deletedCategoryIds()) {
            categories.findByUserIdAndCategoryId(userId, id).ifPresent(row -> {
                if (row.getDeletedAt() == null) {
                    row.setDeletedAt(now);
                    row.setServerUpdatedAt(now);
                    categories.save(row);
                }
            });
        }

        // ---- outgoing changes since the cursor ----
        List<SyncedTask> changed = since == null
                ? tasks.findByUserIdOrderByServerUpdatedAtAsc(userId)
                : tasks.findByUserIdAndServerUpdatedAtGreaterThanEqualOrderByServerUpdatedAtAsc(userId, since);
        List<TaskDto> outTasks = new ArrayList<>();
        List<UUID> outDeleted = new ArrayList<>();
        for (SyncedTask t : changed) {
            if (t.getDeletedAt() != null) {
                if (since != null) {
                    outDeleted.add(t.getTaskId());
                }
            } else {
                outTasks.add(toDto(t));
            }
        }
        List<UserCategoryRow> changedCats = since == null ? categories.findByUserId(userId)
                : categories.findByUserIdAndServerUpdatedAtGreaterThanEqual(userId, since);
        List<CategoryDto> outCats = new ArrayList<>();
        List<String> outDeletedCats = new ArrayList<>();
        for (UserCategoryRow c : changedCats) {
            if (c.getDeletedAt() != null) {
                if (since != null) {
                    outDeletedCats.add(c.getCategoryId());
                }
            } else {
                outCats.add(new CategoryDto(c.getCategoryId(), c.getName(), iso(c.getClientUpdatedAt())));
            }
        }
        List<TutorialState> outTutorials = new ArrayList<>();
        List<Tutorial> changedTutorials = since == null
                ? tutorials.findByUserIdOrderByUpdatedAtDesc(userId, org.springframework.data.domain.PageRequest.of(0, TutorialService.MAX_TUTORIALS_PER_USER))
                : tutorials.findByUserIdAndUpdatedAtGreaterThanEqual(userId, since);
        for (Tutorial t : changedTutorials) {
            outTutorials.add(new TutorialState(t.getTaskId().toString(), t.getStatus().name().toLowerCase(Locale.ROOT),
                    iso(t.getUpdatedAt())));
        }
        String cursor = Long.toString(now.minus(CURSOR_OVERLAP).toEpochMilli());
        return new Outcome(new SyncResponse(cursor, outTasks, outDeleted, outCats, outDeletedCats, outTutorials), needTutorial);
    }

    private static void copy(TaskDto dto, SyncedTask row, Instant edited) {
        String title = InputSanitizer.clean(dto.title(), 200);
        if (title.isEmpty()) {
            throw ApiException.badRequest("INVALID_TASK", "A reminder needs a title.");
        }
        row.setTitle(title);
        row.setCategoryId(dto.categoryId());
        row.setDueDate(parseInstant(dto.dueDate(), "dueDate"));
        row.setReminderOffsets(dto.reminderOffsetsMinutes() == null ? List.of() : dto.reminderOffsetsMinutes());
        row.setPrepItems(InputSanitizer.clean(dto.prepItems(), 30, 100));
        row.setCompletionMode(dto.completionMode() == null ? "diy" : dto.completionMode());
        row.setRecurrence(dto.recurrence() == null ? "never" : dto.recurrence());
        row.setPriority(dto.priority() == null ? "medium" : dto.priority());
        row.setPrepReminderEnabled(dto.prepReminderEnabled() == null || dto.prepReminderEnabled());
        row.setAlarmEnabled(Boolean.TRUE.equals(dto.alarmEnabled()));
        row.setLiveActivityEnabled(Boolean.TRUE.equals(dto.liveActivityEnabled()));
        row.setCompleted(Boolean.TRUE.equals(dto.completed()));
        if (row.getClientCreatedAt() == null && dto.createdAt() != null) {
            row.setClientCreatedAt(parseInstant(dto.createdAt(), "createdAt"));
        }
        row.setClientUpdatedAt(edited);
    }

    static TaskDto toDto(SyncedTask t) {
        return new TaskDto(t.getTaskId(), t.getTitle(), t.getCategoryId(), iso(t.getDueDate()), t.getReminderOffsets(),
                t.getPrepItems(), t.getCompletionMode(), t.getRecurrence(), t.getPriority(), t.isPrepReminderEnabled(),
                t.isAlarmEnabled(), t.isLiveActivityEnabled(), t.isCompleted(), iso(t.getClientCreatedAt()),
                iso(t.getClientUpdatedAt()));
    }

    static Instant parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            return Instant.ofEpochMilli(Long.parseLong(cursor.trim()));
        } catch (NumberFormatException e) {
            throw ApiException.badRequest("INVALID_CURSOR", "Sync cursor is invalid. Sync again from scratch.");
        }
    }

    static Instant parseInstant(String value, String field) {
        try {
            return Instant.parse(value.trim());
        } catch (DateTimeParseException | NullPointerException e) {
            throw ApiException.badRequest("INVALID_DATE", "Invalid date in " + field + ".");
        }
    }

    static Instant clamp(Instant edited, Instant now) {
        Instant max = now.plus(CLOCK_SKEW);
        return edited.isAfter(max) ? now : edited;
    }

    static String iso(Instant i) {
        return i == null ? null : i.truncatedTo(ChronoUnit.SECONDS).toString();
    }
}
