package com.derekgelvez.user.model;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Server copy of one reminder from the user's phone (the phone's TaskItem). Keyed by
 * (userId, taskId); taskId is the phone's UUID. Deleting on the phone leaves a tombstone
 * (deletedAt) so other devices learn about the deletion on their next sync.
 */
@Entity
@Table(name = "tasks")
public class SyncedTask {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "task_id", nullable = false, updatable = false)
    private UUID taskId;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(name = "category_id", nullable = false, length = 60)
    private String categoryId;

    @Column(name = "due_date", nullable = false)
    private Instant dueDate;

    @Convert(converter = IntListConverter.class)
    @Column(name = "reminder_offsets", nullable = false)
    private List<Integer> reminderOffsets = new ArrayList<>();

    @Convert(converter = StringListConverter.class)
    @Column(name = "prep_items", nullable = false)
    private List<String> prepItems = new ArrayList<>();

    @Column(name = "completion_mode", nullable = false, length = 20)
    private String completionMode = "diy";

    @Column(nullable = false, length = 10)
    private String recurrence = "never";

    @Column(nullable = false, length = 10)
    private String priority = "medium";

    @Column(name = "prep_reminder_enabled", nullable = false)
    private boolean prepReminderEnabled = true;

    @Column(name = "alarm_enabled", nullable = false)
    private boolean alarmEnabled;

    @Column(name = "live_activity_enabled", nullable = false)
    private boolean liveActivityEnabled;

    @Column(nullable = false)
    private boolean completed;

    @Column(name = "client_created_at")
    private Instant clientCreatedAt;

    /** The phone's last-edit time: decides which copy wins when two devices edit the same task. */
    @Column(name = "client_updated_at", nullable = false)
    private Instant clientUpdatedAt;

    /** When the server last changed this row: what sync cursors compare against. */
    @Column(name = "server_updated_at", nullable = false)
    private Instant serverUpdatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected SyncedTask() {
    }

    public SyncedTask(UUID userId, UUID taskId) {
        this.userId = userId;
        this.taskId = taskId;
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public UUID getTaskId() { return taskId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getCategoryId() { return categoryId; }
    public void setCategoryId(String categoryId) { this.categoryId = categoryId; }
    public Instant getDueDate() { return dueDate; }
    public void setDueDate(Instant dueDate) { this.dueDate = dueDate; }
    public List<Integer> getReminderOffsets() { return reminderOffsets; }
    public void setReminderOffsets(List<Integer> v) { this.reminderOffsets = new ArrayList<>(v); }
    public List<String> getPrepItems() { return prepItems; }
    public void setPrepItems(List<String> v) { this.prepItems = new ArrayList<>(v); }
    public String getCompletionMode() { return completionMode; }
    public void setCompletionMode(String v) { this.completionMode = v; }
    public String getRecurrence() { return recurrence; }
    public void setRecurrence(String v) { this.recurrence = v; }
    public String getPriority() { return priority; }
    public void setPriority(String v) { this.priority = v; }
    public boolean isPrepReminderEnabled() { return prepReminderEnabled; }
    public void setPrepReminderEnabled(boolean v) { this.prepReminderEnabled = v; }
    public boolean isAlarmEnabled() { return alarmEnabled; }
    public void setAlarmEnabled(boolean v) { this.alarmEnabled = v; }
    public boolean isLiveActivityEnabled() { return liveActivityEnabled; }
    public void setLiveActivityEnabled(boolean v) { this.liveActivityEnabled = v; }
    public boolean isCompleted() { return completed; }
    public void setCompleted(boolean v) { this.completed = v; }
    public Instant getClientCreatedAt() { return clientCreatedAt; }
    public void setClientCreatedAt(Instant v) { this.clientCreatedAt = v; }
    public Instant getClientUpdatedAt() { return clientUpdatedAt; }
    public void setClientUpdatedAt(Instant v) { this.clientUpdatedAt = v; }
    public Instant getServerUpdatedAt() { return serverUpdatedAt; }
    public void setServerUpdatedAt(Instant v) { this.serverUpdatedAt = v; }
    public Instant getDeletedAt() { return deletedAt; }
    public void setDeletedAt(Instant v) { this.deletedAt = v; }
}
