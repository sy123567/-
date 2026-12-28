package com.trip.adaptive.controller;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.trip.adaptive.domain.ItineraryNode;
import com.trip.adaptive.domain.NodeNote;
import com.trip.adaptive.domain.Route;
import com.trip.adaptive.domain.Trip;
import com.trip.adaptive.service.IdempotencyService;
import com.trip.adaptive.service.TripService;

@RestController
@RequestMapping("/api/trips")
public class TripController {
  private final TripService s;
  private final IdempotencyService idempotency;
  private final ObjectMapper mapper;

  public TripController(TripService s, IdempotencyService idempotency, ObjectMapper mapper) {
    this.s = s;
    this.idempotency = idempotency;
    this.mapper = mapper;
  }

  @GetMapping
  public List<Trip> all(Authentication authentication) {
    return s.all(currentUser(authentication));
  }

  @GetMapping("/{id}")
  public Trip get(@PathVariable Long id, Authentication authentication) {
    return s.requireMember(id, currentUser(authentication));
  }

  @PostMapping
  public ResponseEntity<Trip> create(
      @RequestParam Long groupId,
      @RequestBody Trip t,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    com.trip.adaptive.domain.User user = currentUser(authentication);
    return ResponseEntity.status(201)
        .body(
            idempotency.execute(
                user.getId(),
                "POST /api/trips?groupId=" + groupId,
                idemKey,
                payload(Map.of("groupId", groupId, "trip", t)),
                Trip.class,
                () -> s.create(t, groupId, user)));
  }

  @DeleteMapping("/{id}")
  public ResponseEntity<Void> delete(
      @PathVariable Long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    com.trip.adaptive.domain.User user = currentUser(authentication);
    idempotency.execute(
        user.getId(),
        "DELETE /api/trips/" + id,
        idemKey,
        String.valueOf(id),
        Boolean.class,
        () -> {
          s.delete(id, user);
          return true;
        });
    return ResponseEntity.noContent().build();
  }

  @GetMapping("/{id}/nodes")
  public List<ItineraryNode> nodes(@PathVariable Long id, Authentication authentication) {
    s.requireMember(id, currentUser(authentication));
    return s.nodes(id);
  }

  @PostMapping("/{id}/nodes")
  public ItineraryNode node(
      @PathVariable Long id,
      @RequestBody ItineraryNode n,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    com.trip.adaptive.domain.User user = currentUser(authentication);
    return idempotency.execute(
        user.getId(),
        "POST /api/trips/" + id + "/nodes",
        idemKey,
        payload(n),
        ItineraryNode.class,
        () -> s.addNode(id, n, user));
  }

  @PutMapping("/{id}/nodes/{nodeId}")
  public ItineraryNode updateNode(
      @PathVariable Long id,
      @PathVariable Long nodeId,
      @RequestBody ItineraryNode n,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    com.trip.adaptive.domain.User user = currentUser(authentication);
    return idempotency.execute(
        user.getId(),
        "PUT /api/trips/" + id + "/nodes/" + nodeId,
        idemKey,
        payload(n),
        ItineraryNode.class,
        () -> s.updateNode(id, nodeId, n, user));
  }

  @DeleteMapping("/{id}/nodes/{nodeId}")
  public ResponseEntity<Void> deleteNode(
      @PathVariable Long id,
      @PathVariable Long nodeId,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    com.trip.adaptive.domain.User user = currentUser(authentication);
    idempotency.execute(
        user.getId(),
        "DELETE /api/trips/" + id + "/nodes/" + nodeId,
        idemKey,
        String.valueOf(nodeId),
        Boolean.class,
        () -> {
          s.deleteNode(id, nodeId, user);
          return true;
        });
    return ResponseEntity.noContent().build();
  }

  @GetMapping("/{tripId}/nodes/{nodeId}/notes")
  public List<NoteView> notes(
      @PathVariable Long tripId, @PathVariable Long nodeId, Authentication authentication) {
    s.requireMember(tripId, currentUser(authentication));
    return s.notes(tripId, nodeId).stream().map(TripController::noteView).toList();
  }

  @PostMapping("/{tripId}/nodes/{nodeId}/notes")
  public NoteView addNote(
      @PathVariable Long tripId,
      @PathVariable Long nodeId,
      @RequestBody NoteRequest request,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey,
      Authentication authentication) {
    com.trip.adaptive.domain.User user = currentUser(authentication);
    s.requireMember(tripId, user);
    return idempotency.execute(
        user.getId(),
        "POST /api/trips/" + tripId + "/nodes/" + nodeId + "/notes",
        idemKey,
        request.toString(),
        NoteView.class,
        () -> noteView(s.addNote(tripId, nodeId, user, request.content())));
  }

  @GetMapping("/{id}/routes")
  public List<Route> routes(@PathVariable Long id, Authentication authentication) {
    s.requireMember(id, currentUser(authentication));
    return s.routes(id);
  }

  private com.trip.adaptive.domain.User currentUser(Authentication authentication) {
    return (com.trip.adaptive.domain.User) authentication.getPrincipal();
  }

  private String payload(Object value) {
    try {
      return mapper.writeValueAsString(value);
    } catch (JsonProcessingException ex) {
      throw new IllegalArgumentException("请求内容无法序列化", ex);
    }
  }

  private static NoteView noteView(NodeNote note) {
    return new NoteView(
        note.getId(),
        note.getContent(),
        note.getAuthor().getId(),
        note.getAuthor().getName(),
        note.getCreatedAt());
  }

  public record NoteRequest(String content) {}

  public record NoteView(
      Long id, String content, Long authorId, String authorName, LocalDateTime createdAt) {}
}
