package com.trip.adaptive.controller;

import java.util.Map;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.core.type.TypeReference;
import com.trip.adaptive.domain.User;
import com.trip.adaptive.service.PlanningService;
import com.trip.adaptive.service.IdempotencyService;
import com.trip.adaptive.service.TripService;

@RestController
@RequestMapping("/api/groups")
public class PlanningController {
  private final PlanningService s;
  private final TripService trips;
  private final IdempotencyService idempotency;

  public PlanningController(
      PlanningService s, TripService trips, IdempotencyService idempotency) {
    this.s = s;
    this.trips = trips;
    this.idempotency = idempotency;
  }

  @PostMapping("/{id}/plan")
  public Map<String, Object> plan(
      @PathVariable Long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    User user = (User) authentication.getPrincipal();
    trips.requireGroupMember(id, user);
    return idempotency.execute(
        user.getId(),
        "POST /api/groups/" + id + "/plan",
        idemKey,
        String.valueOf(id),
        new TypeReference<Map<String, Object>>() {},
        () -> {
          var r = s.generateInitialPlan(id);
          return Map.of("trip", r.trip(), "explanation", r.explanation());
        });
  }
}
