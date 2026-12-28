package com.trip.adaptive.monitor.controller;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.trip.adaptive.domain.AlternativePlan;
import com.trip.adaptive.domain.PlanVote;
import com.trip.adaptive.domain.Trip;
import com.trip.adaptive.domain.User;
import com.trip.adaptive.dto.Requests.VoteRequest;
import com.trip.adaptive.monitor.service.TripMonitorGuard;
import com.trip.adaptive.monitor.service.VotingService;
import com.trip.adaptive.service.IdempotencyService;
import com.trip.adaptive.service.TripService;

@RestController
@RequestMapping("/api/plans")
public class VoteController {
  private final VotingService s;
  private final TripMonitorGuard guard;
  private final TripService trips;
  private final IdempotencyService idempotency;

  public VoteController(
      VotingService s, TripMonitorGuard guard, TripService trips, IdempotencyService idempotency) {
    this.s = s;
    this.guard = guard;
    this.trips = trips;
    this.idempotency = idempotency;
  }

  @PostMapping("/{id}/start-voting")
  public AlternativePlan start(
      @PathVariable Long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    User user = currentUser(authentication);
    Long tripId = s.tripIdOf(id);
    trips.requireMember(tripId, user);
    return idempotency.execute(
        user.getId(),
        "POST /api/plans/" + id + "/start-voting",
        idemKey,
        String.valueOf(id),
        AlternativePlan.class,
        () -> guard.runExclusively(tripId, () -> s.start(id)));
  }

  @PostMapping("/{id}/votes")
  public PlanVote vote(
      @PathVariable Long id,
      @Valid @RequestBody VoteRequest r,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    User user = currentUser(authentication);
    trips.requireMember(s.tripIdOf(id), user);
    return idempotency.execute(
        user.getId(),
        "POST /api/plans/" + id + "/votes",
        idemKey,
        r.memberId() + "|" + r.choice() + "|" + r.comment(),
        PlanVote.class,
        () -> guard.runExclusively(
            s.tripIdOf(id),
            () -> s.vote(id, r.memberId(), user.getId(), r.choice(), r.comment())));
  }

  @GetMapping("/{id}/votes")
  public List<PlanVote> votes(@PathVariable Long id, Authentication authentication) {
    trips.requireMember(s.tripIdOf(id), currentUser(authentication));
    return s.votes(id);
  }

  @PostMapping("/{id}/tally")
  public Trip tally(
      @PathVariable Long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    User user = currentUser(authentication);
    Long tripId = s.tripIdOf(id);
    trips.requireMember(tripId, user);
    return idempotency.execute(
        user.getId(),
        "POST /api/plans/" + id + "/tally",
        idemKey,
        String.valueOf(id),
        Trip.class,
        () -> guard.runExclusively(tripId, () -> s.tally(id)));
  }

  @PostMapping("/{id}/revert")
  public Trip revert(
      @PathVariable Long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    User user = currentUser(authentication);
    Long tripId = s.tripIdOf(id);
    trips.requireMember(tripId, user);
    return idempotency.execute(
        user.getId(),
        "POST /api/plans/" + id + "/revert",
        idemKey,
        String.valueOf(id),
        Trip.class,
        () -> guard.runExclusively(tripId, () -> s.revert(id)));
  }

  private User currentUser(Authentication authentication) {
    return (User) authentication.getPrincipal();
  }
}
