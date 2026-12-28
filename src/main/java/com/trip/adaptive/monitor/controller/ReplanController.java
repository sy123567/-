package com.trip.adaptive.monitor.controller;

import java.util.List;

import jakarta.validation.constraints.NotBlank;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.core.type.TypeReference;
import com.trip.adaptive.domain.NodeChange;
import com.trip.adaptive.domain.User;
import com.trip.adaptive.monitor.service.ReplacementCandidateService.Candidate;
import com.trip.adaptive.monitor.service.ReplanningService;
import com.trip.adaptive.monitor.service.TripMonitorGuard;
import com.trip.adaptive.service.IdempotencyService;
import com.trip.adaptive.service.TripService;

@RestController
@RequestMapping("/api")
public class ReplanController {
  private final ReplanningService s;
  private final TripMonitorGuard guard;
  private final TripService trips;
  private final IdempotencyService idempotency;

  public ReplanController(
      ReplanningService s,
      TripMonitorGuard guard,
      TripService trips,
      IdempotencyService idempotency) {
    this.s = s;
    this.guard = guard;
    this.trips = trips;
    this.idempotency = idempotency;
  }

  @PostMapping("/trips/{id}/replan")
  public List<?> generate(
      @PathVariable Long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    User user = (User) authentication.getPrincipal();
    trips.requireMember(id, user);
    return idempotency.execute(
        user.getId(),
        "POST /api/trips/" + id + "/replan",
        idemKey,
        String.valueOf(id),
        new TypeReference<java.util.List<com.trip.adaptive.domain.AlternativePlan>>() {},
        () -> guard.runExclusively(id, () -> s.generate(id)));
  }

  @GetMapping("/trips/{id}/plans")
  public List<?> list(@PathVariable Long id, Authentication authentication) {
    trips.requireMember(id, currentUser(authentication));
    return s.list(id);
  }

  @GetMapping("/trips/{id}/plans/history")
  public List<?> history(@PathVariable Long id, Authentication authentication) {
    trips.requireMember(id, currentUser(authentication));
    return s.history(id);
  }

  @GetMapping("/plans/{id}")
  public Object get(@PathVariable Long id, Authentication authentication) {
    trips.requireMember(s.tripIdOfPlan(id), currentUser(authentication));
    return s.get(id);
  }

  /** 某个节点变更可选的替代地点（已通过预算/体力/饮食/天气/事件校验）。 */
  @GetMapping("/plan-changes/{changeId}/candidates")
  public List<Candidate> candidates(@PathVariable Long changeId, Authentication authentication) {
    trips.requireMember(s.tripIdOfChange(changeId), currentUser(authentication));
    return s.candidatesFor(changeId);
  }

  /** 成员改选替代地点。 */
  @PutMapping("/plan-changes/{changeId}/replacement")
  public NodeChange choose(
      @PathVariable Long changeId,
      @RequestBody CandidateSelection body,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    User user = currentUser(authentication);
    Long tripId = s.tripIdOfChange(changeId);
    trips.requireMember(tripId, user);
    return idempotency.execute(
        user.getId(),
        "PUT /api/plan-changes/" + changeId + "/replacement",
        idemKey,
        body.name() + "|" + body.lat() + "|" + body.lng(),
        NodeChange.class,
        () ->
            guard.runExclusively(
                tripId,
                () ->
                    s.chooseReplacement(
                        changeId,
                        Candidate.of(body.name(), body.lat(), body.lng(), null, "member", ""))));
  }

  private User currentUser(Authentication authentication) {
    return (User) authentication.getPrincipal();
  }

  public record CandidateSelection(@NotBlank String name, double lat, double lng) {}
}
