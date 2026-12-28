package com.trip.adaptive.repository;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.trip.adaptive.domain.NodeChange;

public interface NodeChangeRepository extends JpaRepository<NodeChange, Long> {
  List<NodeChange> findByPlanId(Long planId);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select c from NodeChange c where c.id = :id")
  Optional<NodeChange> findByIdForUpdate(@Param("id") Long id);
}
