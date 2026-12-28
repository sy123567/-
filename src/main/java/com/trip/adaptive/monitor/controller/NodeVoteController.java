package com.trip.adaptive.monitor.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.trip.adaptive.domain.Enums;
import com.trip.adaptive.domain.User;
import com.trip.adaptive.monitor.service.NodeCandidateVotingService;
import com.trip.adaptive.monitor.service.NodeCandidateVotingService.NodeVoteTally;
import com.trip.adaptive.monitor.service.TripMonitorGuard;
import com.trip.adaptive.service.IdempotencyService;
import com.trip.adaptive.service.TripService;

/** 节点级投票：成员共同决定某个受影响节点换到哪里。 */
@RestController
@RequestMapping("/api/plan-changes/{changeId}/node-votes")
public class NodeVoteController {
  private final NodeCandidateVotingService s;
  private final TripService trips;
  private final TripMonitorGuard guard;
  private final IdempotencyService idempotency;

  public NodeVoteController(
      NodeCandidateVotingService s,
      TripService trips,
      TripMonitorGuard guard,
      IdempotencyService idempotency) {
    this.s = s;
    this.trips = trips;
    this.guard = guard;
    this.idempotency = idempotency;
  }

  @GetMapping
  public NodeVoteTally summary(@PathVariable Long changeId, Authentication authentication) {
    trips.requireMember(s.tripIdOf(changeId), (User) authentication.getPrincipal());
    return s.summary(changeId);
  }

  @PostMapping
  public NodeVoteTally vote(
      @PathVariable Long changeId,
      @Valid @RequestBody NodeVoteRequest r,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    User user = (User) authentication.getPrincipal();
    Long tripId = s.tripIdOf(changeId);
    trips.requireMember(tripId, user);
    return idempotency.execute(
        user.getId(),
        "POST /api/plan-changes/" + changeId + "/node-votes",
        idemKey,
        r.memberId()
            + "|"
            + r.choice()
            + "|"
            + r.placeName()
            + "|"
            + r.lat()
            + "|"
            + r.lng()
            + "|"
            + r.comment(),
        NodeVoteTally.class,
        () ->
            guard.runExclusively(
                tripId,
                () ->
                    s.vote(
                        changeId,
                        r.memberId(),
                        user.getId(),
                        r.choice(),
                        r.placeName(),
                        r.lat(),
                        r.lng(),
                        r.comment())));
  }

  /** 提前计票（例如群主想在全员投完前定案）。 */
  @PostMapping("/tally")
  public NodeVoteTally tally(
      @PathVariable Long changeId,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    User user = (User) authentication.getPrincipal();
    Long tripId = s.tripIdOf(changeId);
    trips.requireMember(tripId, user);
    return idempotency.execute(
        user.getId(),
        "POST /api/plan-changes/" + changeId + "/node-votes/tally",
        idemKey,
        String.valueOf(changeId),
        NodeVoteTally.class,
        () -> guard.runExclusively(tripId, () -> s.tally(changeId)));
  }

  public record NodeVoteRequest(
      @NotNull Long memberId,
      @NotNull Enums.NodeVoteChoice choice,
      String placeName,
      Double lat,
      Double lng,
      String comment) {}
}
