package com.derekgelvez.user.repository;

import com.derekgelvez.user.model.AiGuideCache;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

public interface AiGuideCacheRepository extends JpaRepository<AiGuideCache, String> {
    @Modifying
    @Query(value = "DELETE FROM app.ai_guide_cache WHERE expires_at < :now", nativeQuery = true)
    int purgeExpired(@Param("now") Instant now);
}
