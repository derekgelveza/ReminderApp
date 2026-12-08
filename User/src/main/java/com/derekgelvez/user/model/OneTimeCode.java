package com.derekgelvez.user.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** Emailed six-digit code (email verification or password reset). Only an HMAC of the code is stored. */
@Entity
@Table(name = "one_time_codes")
public class OneTimeCode {
    public enum Purpose { VERIFY_EMAIL, RESET_PASSWORD }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Purpose purpose;

    @Column(name = "code_hash", length = 64)
    private String codeHash;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "last_sent_at")
    private Instant lastSentAt;

    @Column(name = "send_window_start")
    private Instant sendWindowStart;

    @Column(name = "send_count", nullable = false)
    private int sendCount;

    protected OneTimeCode() {
    }

    public OneTimeCode(UUID userId, Purpose purpose) {
        this.userId = userId;
        this.purpose = purpose;
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public Purpose getPurpose() { return purpose; }
    public String getCodeHash() { return codeHash; }
    public void setCodeHash(String codeHash) { this.codeHash = codeHash; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
    public int getAttempts() { return attempts; }
    public void setAttempts(int attempts) { this.attempts = attempts; }
    public Instant getLastSentAt() { return lastSentAt; }
    public void setLastSentAt(Instant lastSentAt) { this.lastSentAt = lastSentAt; }
    public Instant getSendWindowStart() { return sendWindowStart; }
    public void setSendWindowStart(Instant sendWindowStart) { this.sendWindowStart = sendWindowStart; }
    public int getSendCount() { return sendCount; }
    public void setSendCount(int sendCount) { this.sendCount = sendCount; }
}
