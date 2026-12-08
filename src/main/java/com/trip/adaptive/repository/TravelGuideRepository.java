package com.trip.adaptive.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.trip.adaptive.domain.TravelGuide;

public interface TravelGuideRepository extends JpaRepository<TravelGuide, Long> {
  @Query("select g.id from TravelGuide g")
  List<Long> findAllIds();

  List<TravelGuide> findAllByOrderByCreatedAtDesc();

  List<TravelGuide> findByAuthorIdOrderByCreatedAtDesc(Long authorId);

  boolean existsByTitle(String title);
}
