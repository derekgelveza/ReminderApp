package com.derekgelvez.user.service;

import com.derekgelvez.user.config.AppProperties;
import com.derekgelvez.user.model.OneTimeCode;
import com.derekgelvez.user.repository.OneTimeCodeRepository;
import com.derekgelvez.user.security.Secrets;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Issues and checks emailed six-digit codes.
 *
 * - Stored as HMAC-SHA256(pepper, purpose:userId:code), never in plain text.
 * - Expire after 15 minutes; one live code per user per purpose (a new one replaces the old).
 * - 5 wrong guesses burns the code: 5 tries out of 1,000,000 makes guessing hopeless.
 * - Resend cooldown of 60 s and at most 10 sends per 24 h per purpose, so the endpoint
 *   can't be used to flood someone's inbox or burn the mail quota.
 */
@Service
public class CodeService {
    static final Duration TTL = Duration.ofMinutes(15);
    static final int MAX_ATTEMPTS = 5;
    static final Duration RESEND_COOLDOWN = Duration.ofSeconds(60);
    static final int MAX_SENDS_PER_DAY = 10;

    public enum Result { OK, INVALID }

    private final OneTimeCodeRepository repository;
    private final byte[] pepper;

    public CodeService(OneTimeCodeRepository repository, AppProperties properties) {
        this.repository = repository;
        this.pepper = Secrets.decodeKey(properties.security().codePepper(), "CODE_PEPPER", 32);
    }

    /** @return the plain code to email, or empty when the cooldown or daily cap blocks sending. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> issue(UUID userId, OneTimeCode.Purpose purpose) {
        Instant now = Instant.now();
        OneTimeCode row = repository.findForUpdate(userId, purpose).orElseGet(() -> new OneTimeCode(userId, purpose));
        if (row.getLastSentAt() != null && row.getLastSentAt().plus(RESEND_COOLDOWN).isAfter(now)) {
            return Optional.empty();
        }
        if (row.getSendWindowStart() == null || row.getSendWindowStart().plus(Duration.ofDays(1)).isBefore(now)) {
            row.setSendWindowStart(now);
            row.setSendCount(0);
        }
        if (row.getSendCount() >= MAX_SENDS_PER_DAY) {
            return Optional.empty();
        }
        String code = Secrets.randomSixDigitCode();
        row.setCodeHash(hash(userId, purpose, code));
        row.setExpiresAt(now.plus(TTL));
        row.setAttempts(0);
        row.setLastSentAt(now);
        row.setSendCount(row.getSendCount() + 1);
        repository.save(row);
        return Optional.of(code);
    }

    /**
     * Checks a code. A correct code is consumed. Wrong guesses count toward the limit and
     * are committed even though the caller then rejects the request (noRollbackFor).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Result consume(UUID userId, OneTimeCode.Purpose purpose, String code) {
        Optional<OneTimeCode> found = repository.findForUpdate(userId, purpose);
        if (found.isEmpty()) {
            return Result.INVALID;
        }
        OneTimeCode row = found.get();
        if (row.getCodeHash() == null || row.getExpiresAt() == null || row.getExpiresAt().isBefore(Instant.now())) {
            return Result.INVALID;
        }
        if (Secrets.constantTimeEquals(row.getCodeHash(), hash(userId, purpose, code))) {
            row.setCodeHash(null);
            row.setExpiresAt(null);
            row.setAttempts(0);
            repository.save(row);
            return Result.OK;
        }
        row.setAttempts(row.getAttempts() + 1);
        if (row.getAttempts() >= MAX_ATTEMPTS) {
            row.setCodeHash(null);
            row.setExpiresAt(null);
        }
        repository.save(row);
        return Result.INVALID;
    }

    private String hash(UUID userId, OneTimeCode.Purpose purpose, String code) {
        return Secrets.hmac(pepper, purpose.name() + ":" + userId + ":" + code);
    }
}
