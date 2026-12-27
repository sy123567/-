package com.trip.adaptive.monitor.controller;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.security.core.Authentication;
import com.trip.adaptive.domain.User;
import com.trip.adaptive.repository.ChangeLogRepository;
import com.trip.adaptive.service.TripService;

@RestController
@RequestMapping("/api/trips")
public class ChangeLogController {
  private final ChangeLogRepository repo;
  private final TripService trips;

  public ChangeLogController(ChangeLogRepository r, TripService trips) {
    repo = r;
    this.trips = trips;
  }

  @GetMapping("/{id}/changelogs")
  public List<?> list(@PathVariable Long id, Authentication authentication) {
    trips.requireMember(id, (User) authentication.getPrincipal());
    return repo.findByTripId(id);
  }
}
