package com.trip.adaptive.repository;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.trip.adaptive.domain.IdempotencyRecord;

public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, Long> {
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "select r from IdempotencyRecord r where r.userId = :userId and r.endpoint = :endpoint"
          + " and r.idemKey = :idemKey")
  Optional<IdempotencyRecord> findForUpdate(
      @Param("userId") Long userId,
      @Param("endpoint") String endpoint,
      @Param("idemKey") String idemKey);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select r from IdempotencyRecord r where r.id = :id")
  Optional<IdempotencyRecord> findByIdForUpdate(@Param("id") Long id);
}
