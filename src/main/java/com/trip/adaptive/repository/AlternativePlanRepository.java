package com.trip.adaptive.repository;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.trip.adaptive.domain.AlternativePlan;
import com.trip.adaptive.domain.Enums;

public interface AlternativePlanRepository extends JpaRepository<AlternativePlan, Long> {
  List<AlternativePlan> findByTripId(Long tripId);

  List<AlternativePlan> findByTripIdAndStatus(Long tripId, Enums.PlanStatus status);

  List<AlternativePlan> findByTripIdAndArchivedFalse(Long tripId);

  List<AlternativePlan> findByTripIdAndArchivedFalseAndStatus(Long tripId, Enums.PlanStatus status);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select p from AlternativePlan p where p.id = :id")
  Optional<AlternativePlan> findByIdForUpdate(@Param("id") Long id);
}
