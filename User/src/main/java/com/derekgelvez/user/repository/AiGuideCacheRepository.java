package com.derekgelvez.user.repository;

import com.derekgelvez.user.model.AiGuideCache;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

public interface AiGuideCacheRepository extends JpaRepository<AiGuideCache, String> {
    /** YouTube API data may be kept 30 days: drop stale video lists, keep the guide text. */
    @Modifying
    @Query(value = "UPDATE app.ai_guide_cache SET videos = '' WHERE expires_at < :now AND videos <> ''", nativeQuery = true)
    int clearExpiredVideos(@Param("now") Instant now);
}
