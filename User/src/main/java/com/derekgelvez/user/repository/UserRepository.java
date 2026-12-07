package com.derekgelvez.user.repository;

import com.derekgelvez.user.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {
    Optional<User> findByEmail(String email);

    /** Hard delete. Foreign keys in db/schema.sql cascade to codes, tokens, tutorials, reports and usage. */
    @Modifying
    @Query(value = "DELETE FROM app.users WHERE id = :id", nativeQuery = true)
    int hardDelete(@Param("id") UUID id);

    /** Abandoned signups are purged so a squatted, never-verified email frees up again. */
    @Modifying
    @Query(value = "DELETE FROM app.users WHERE enabled = false AND created_at < :cutoff", nativeQuery = true)
    int deleteUnverifiedBefore(@Param("cutoff") Instant cutoff);
}
