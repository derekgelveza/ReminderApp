package com.derekgelvez.user.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** Server copy of a user-made category from the phone (UserCategory, id "custom-<uuid>"). */
@Entity
@Table(name = "user_categories")
public class UserCategoryRow {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "category_id", nullable = false, updatable = false, length = 60)
    private String categoryId;

    @Column(nullable = false, length = 50)
    private String name;

    @Column(name = "client_updated_at", nullable = false)
    private Instant clientUpdatedAt;

    @Column(name = "server_updated_at", nullable = false)
    private Instant serverUpdatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected UserCategoryRow() {
    }

    public UserCategoryRow(UUID userId, String categoryId) {
        this.userId = userId;
        this.categoryId = categoryId;
    }

    public String getCategoryId() { return categoryId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Instant getClientUpdatedAt() { return clientUpdatedAt; }
    public void setClientUpdatedAt(Instant v) { this.clientUpdatedAt = v; }
    public Instant getServerUpdatedAt() { return serverUpdatedAt; }
    public void setServerUpdatedAt(Instant v) { this.serverUpdatedAt = v; }
    public Instant getDeletedAt() { return deletedAt; }
    public void setDeletedAt(Instant v) { this.deletedAt = v; }
}
