package com.derekgelvez.user.service;

import com.derekgelvez.user.config.AppProperties;
import com.derekgelvez.user.model.RefreshToken;
import com.derekgelvez.user.repository.RefreshTokenRepository;
import com.derekgelvez.user.security.Secrets;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Rotating refresh tokens with reuse detection. See RefreshToken for the model. */
@Service
public class RefreshTokenService {
    public record Rotation(UUID userId, String newToken) {
    }

    private final RefreshTokenRepository repository;
    private final Duration ttl;

    public RefreshTokenService(RefreshTokenRepository repository, AppProperties properties) {
        this.repository = repository;
        this.ttl = properties.security().refreshTokenTtl();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String startFamily(UUID userId) {
        return issue(userId, UUID.randomUUID());
    }

    /**
     * Exchanges a refresh token for a new one. Returns empty for unknown, expired or revoked
     * tokens. A revoked token being presented again means it was copied, so the whole family
     * (the attacker's copy and the real user's session) is revoked.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Rotation> rotate(String presented) {
        Instant now = Instant.now();
        Optional<RefreshToken> found = repository.findByHashForUpdate(Secrets.sha256(presented));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        RefreshToken token = found.get();
        if (token.getRevokedAt() != null) {
            repository.revokeFamily(token.getFamilyId(), now);
            return Optional.empty();
        }
        if (token.getExpiresAt().isBefore(now)) {
            return Optional.empty();
        }
        token.setRevokedAt(now);
        repository.save(token);
        return Optional.of(new Rotation(token.getUserId(), issue(token.getUserId(), token.getFamilyId())));
    }

    /** Logout of one device. Only revokes the family if the token is genuine. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void revokeFamilyOf(String presented) {
        repository.findByHashForUpdate(Secrets.sha256(presented))
                .ifPresent(t -> repository.revokeFamily(t.getFamilyId(), Instant.now()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void revokeAll(UUID userId) {
        repository.revokeAllForUser(userId, Instant.now());
    }

    private String issue(UUID userId, UUID familyId) {
        String token = Secrets.randomToken();
        repository.save(new RefreshToken(userId, Secrets.sha256(token), familyId, Instant.now().plus(ttl)));
        return token;
    }
}
