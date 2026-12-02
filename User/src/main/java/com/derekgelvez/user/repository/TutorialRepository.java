package com.derekgelvez.user.repository;

import com.derekgelvez.user.model.Tutorial;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every method takes the owner's id: there is deliberately no lookup by tutorial id alone. */
public interface TutorialRepository extends JpaRepository<Tutorial, UUID> {
    Optional<Tutorial> findByUserIdAndTaskId(UUID userId, UUID taskId);

    List<Tutorial> findByUserIdOrderByUpdatedAtDesc(UUID userId, Pageable pageable);

    long countByUserId(UUID userId);

    long deleteByUserIdAndTaskId(UUID userId, UUID taskId);
}
