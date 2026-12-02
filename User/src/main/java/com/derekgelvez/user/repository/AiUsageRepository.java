package com.derekgelvez.user.repository;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Atomic quota counters. Each method increments only while under the limit and returns
 * the number of rows changed: 1 = allowed, 0 = limit reached. Done in one SQL statement
 * so concurrent requests can't overshoot the quota.
 */
public interface AiUsageRepository extends Repository<com.derekgelvez.user.model.AiGuideCache, String> {

    @Modifying
    @Query(value = """
            INSERT INTO app.ai_usage AS u (user_id, day, count) VALUES (:userId, :day, 1)
            ON CONFLICT (user_id, day) DO UPDATE SET count = u.count + 1
            WHERE u.count < :limit
            """, nativeQuery = true)
    int incrementUserIfBelow(@Param("userId") UUID userId, @Param("day") LocalDate day, @Param("limit") int limit);

    @Modifying
    @Query(value = """
            INSERT INTO app.ai_global_usage AS g (day, count) VALUES (:day, 1)
            ON CONFLICT (day) DO UPDATE SET count = g.count + 1
            WHERE g.count < :limit
            """, nativeQuery = true)
    int incrementGlobalIfBelow(@Param("day") LocalDate day, @Param("limit") int limit);

    @Query(value = "SELECT COALESCE((SELECT count FROM app.ai_usage WHERE user_id = :userId AND day = :day), 0)", nativeQuery = true)
    int usedToday(@Param("userId") UUID userId, @Param("day") LocalDate day);
}
