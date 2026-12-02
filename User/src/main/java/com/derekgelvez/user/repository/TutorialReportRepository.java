package com.derekgelvez.user.repository;

import com.derekgelvez.user.model.TutorialReport;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.UUID;

public interface TutorialReportRepository extends JpaRepository<TutorialReport, UUID> {
    long countByUserIdAndCreatedAtAfter(UUID userId, Instant after);
}
