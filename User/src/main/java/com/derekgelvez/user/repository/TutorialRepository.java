package com.derekgelvez.user.repository;

import com.derekgelvez.user.model.Tutorial;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every method takes the owner's id: there is deliberately no lookup by tutorial id alone. */
public interface TutorialRepository extends JpaRepository<Tutorial, UUID> {
    Optional<Tutorial> findByUserIdAndTaskId(UUID userId, UUID taskId);

    List<Tutorial> findByUserIdOrderByUpdatedAtDesc(UUID userId, Pageable pageable);

    long countByUserId(UUID userId);

    long deleteByUserIdAndTaskId(UUID userId, UUID taskId);

    List<Tutorial> findByUserIdAndUpdatedAtGreaterThanEqual(UUID userId, Instant since);

    /** Jobs lost to a restart: PENDING rows nobody is working on any more. */
    @Modifying
    @Query(value = "UPDATE app.tutorials SET status = 'FAILED', failure_code = 'INTERRUPTED', updated_at = now() "
            + "WHERE status = 'PENDING' AND updated_at < :cutoff", nativeQuery = true)
    int failStalePending(@Param("cutoff") Instant cutoff);
}
