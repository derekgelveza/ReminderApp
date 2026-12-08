package com.derekgelvez.user.repository;

import com.derekgelvez.user.model.UserCategoryRow;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserCategoryRepository extends JpaRepository<UserCategoryRow, UUID> {
    Optional<UserCategoryRow> findByUserIdAndCategoryId(UUID userId, String categoryId);

    List<UserCategoryRow> findByUserIdAndServerUpdatedAtGreaterThanEqual(UUID userId, Instant since);

    List<UserCategoryRow> findByUserId(UUID userId);

    long countByUserIdAndDeletedAtIsNull(UUID userId);

    @Modifying
    @Query(value = "DELETE FROM app.user_categories WHERE deleted_at < :cutoff", nativeQuery = true)
    int purgeTombstones(@Param("cutoff") Instant cutoff);
}
