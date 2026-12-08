package com.derekgelvez.user.repository;

import com.derekgelvez.user.model.OneTimeCode;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface OneTimeCodeRepository extends JpaRepository<OneTimeCode, UUID> {
    /** Row lock so parallel guesses can't race past the attempt limit. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM OneTimeCode c WHERE c.userId = :userId AND c.purpose = :purpose")
    Optional<OneTimeCode> findForUpdate(@Param("userId") UUID userId, @Param("purpose") OneTimeCode.Purpose purpose);
}
