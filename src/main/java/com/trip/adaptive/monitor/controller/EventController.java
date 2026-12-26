package com.trip.adaptive.monitor.controller;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.core.type.TypeReference;
import com.trip.adaptive.domain.ExternalEvent;
import com.trip.adaptive.domain.User;
import com.trip.adaptive.monitor.queue.EventIngestPublisher;
import com.trip.adaptive.monitor.service.EventIngestionService;
import com.trip.adaptive.monitor.service.TripMonitorGuard;
import com.trip.adaptive.service.IdempotencyService;
import com.trip.adaptive.service.TripService;

@RestController
@RequestMapping("/api")
public class EventController {
  private final EventIngestionService s;
  private final TripService trips;
  private final TripMonitorGuard guard;
  private final EventIngestPublisher publisher;
  private final IdempotencyService idempotency;

  public EventController(
      EventIngestionService s,
      TripService trips,
      TripMonitorGuard guard,
      EventIngestPublisher publisher,
      IdempotencyService idempotency) {
    this.s = s;
    this.trips = trips;
    this.guard = guard;
    this.publisher = publisher;
    this.idempotency = idempotency;
  }

  @PostMapping("/events")
  public ResponseEntity<ExternalEvent> ingest(
      @RequestBody ExternalEvent e,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    if (e.getTripId() == null) {
      throw new IllegalArgumentException("事件必须关联行程");
    }
    User user = currentUser(authentication);
    trips.requireMember(e.getTripId(), user);
    ExternalEvent accepted =
        idempotency.execute(
            user.getId(),
            "POST /api/events",
            idemKey,
            e.getTripId() + "|" + e.getSource() + "|" + e.getPlaceName() + "|" + e.getStartTime(),
            ExternalEvent.class,
            () -> {
              publisher.publishExternal(e);
              return e;
            });
    return ResponseEntity.accepted().body(accepted);
  }

  @GetMapping("/events")
  public List<ExternalEvent> all(Authentication authentication) {
    return mine(authentication);
  }

  @GetMapping("/events/active")
  public List<ExternalEvent> active(Authentication authentication) {
    return mine(authentication);
  }

  @GetMapping("/events/mine")
  public List<ExternalEvent> mine(Authentication authentication) {
    Set<Long> tripIds =
        trips.all(currentUser(authentication)).stream()
            .map(trip -> trip.getId())
            .filter(id -> id != null)
            .collect(Collectors.toSet());
    return s.activeForTrips(tripIds);
  }

  @PostMapping("/trips/{id}/events/weather")
  public List<ExternalEvent> weather(
      @PathVariable Long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    User user = currentUser(authentication);
    trips.requireMember(id, user);
    return idempotency.execute(
        user.getId(),
        "POST /api/trips/" + id + "/events/weather",
        idemKey,
        String.valueOf(id),
        new TypeReference<List<ExternalEvent>>() {},
        () -> guard.runExclusively(id, () -> s.ingestWeatherForTrip(id)));
  }

  @PostMapping("/trips/{id}/events/scan")
  public List<ExternalEvent> scan(
      @PathVariable Long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    User user = currentUser(authentication);
    trips.requireMember(id, user);
    return idempotency.execute(
        user.getId(),
        "POST /api/trips/" + id + "/events/scan",
        idemKey,
        String.valueOf(id),
        new TypeReference<List<ExternalEvent>>() {},
        () -> guard.runExclusively(id, () -> s.ingestAllForTrip(id, false)));
  }

  private User currentUser(Authentication authentication) {
    return (User) authentication.getPrincipal();
  }
}
