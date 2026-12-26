package com.trip.adaptive.monitor.controller;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.core.type.TypeReference;
import com.trip.adaptive.domain.ImpactAssessment;
import com.trip.adaptive.domain.User;
import com.trip.adaptive.monitor.service.ImpactMatchingService;
import com.trip.adaptive.monitor.service.RiskScoringService;
import com.trip.adaptive.monitor.service.TripMonitorGuard;
import com.trip.adaptive.service.IdempotencyService;
import com.trip.adaptive.service.TripService;

@RestController
@RequestMapping("/api/trips")
public class ImpactController {
  private final ImpactMatchingService matching;
  private final RiskScoringService risk;
  private final TripService trips;
  private final TripMonitorGuard guard;
  private final IdempotencyService idempotency;

  public ImpactController(
      ImpactMatchingService m,
      RiskScoringService r,
      TripService t,
      TripMonitorGuard g,
      IdempotencyService idempotency) {
    matching = m;
    risk = r;
    trips = t;
    guard = g;
    this.idempotency = idempotency;
  }

  @PostMapping("/{id}/assess")
  public Object assess(
      @PathVariable Long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    User user = currentUser(authentication);
    trips.requireMember(id, user);
    return idempotency.execute(
        user.getId(),
        "POST /api/trips/" + id + "/assess",
        idemKey,
        String.valueOf(id),
        new TypeReference<java.util.List<ImpactAssessment>>() {},
        () -> guard.runExclusively(id, () -> matching.assessTrip(id)));
  }

  @GetMapping("/{id}/impacts")
  public Object impacts(@PathVariable Long id, Authentication authentication) {
    trips.requireMember(id, currentUser(authentication));
    return guard.runExclusively(id, () -> matching.assessTrip(id));
  }

  @GetMapping("/{id}/risk")
  public Object risk(@PathVariable Long id, Authentication authentication) {
    trips.requireMember(id, currentUser(authentication));
    return risk.scoreTrip(id);
  }

  private User currentUser(Authentication authentication) {
    return (User) authentication.getPrincipal();
  }
}
