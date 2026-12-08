package com.derekgelvez.user.repository;

import com.derekgelvez.user.model.SyncedTask;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every method is scoped to one user. */
public interface SyncedTaskRepository extends JpaRepository<SyncedTask, UUID> {
    Optional<SyncedTask> findByUserIdAndTaskId(UUID userId, UUID taskId);

    List<SyncedTask> findByUserIdAndTaskIdIn(UUID userId, Collection<UUID> taskIds);

    List<SyncedTask> findByUserIdAndServerUpdatedAtGreaterThanEqualOrderByServerUpdatedAtAsc(UUID userId, Instant since);

    List<SyncedTask> findByUserIdOrderByServerUpdatedAtAsc(UUID userId);

    long countByUserIdAndDeletedAtIsNull(UUID userId);

    @Modifying
    @Query(value = "DELETE FROM app.tasks WHERE deleted_at < :cutoff", nativeQuery = true)
    int purgeTombstones(@Param("cutoff") Instant cutoff);
}
