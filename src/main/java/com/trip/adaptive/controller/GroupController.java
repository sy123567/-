package com.trip.adaptive.controller;

import java.util.ArrayList;
import java.util.List;

import jakarta.validation.Valid;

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

import com.trip.adaptive.domain.GroupMember;
import com.trip.adaptive.domain.MemberConstraint;
import com.trip.adaptive.domain.TravelGroup;
import com.trip.adaptive.dto.Requests.ConstraintRequest;
import com.trip.adaptive.dto.Requests.GroupRequest;
import com.trip.adaptive.dto.Requests.JoinGroupRequest;
import com.trip.adaptive.dto.Requests.MemberRequest;
import com.trip.adaptive.service.GroupService;
import com.trip.adaptive.service.IdempotencyService;

@RestController
@RequestMapping("/api/groups")
public class GroupController {
  private final GroupService s;
  private final IdempotencyService idempotency;

  public GroupController(GroupService s, IdempotencyService idempotency) {
    this.s = s;
    this.idempotency = idempotency;
  }

  @PostMapping
  public ResponseEntity<TravelGroup> create(
      Authentication authentication,
      @Valid @RequestBody GroupRequest r,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey) {
    com.trip.adaptive.domain.User user = currentUser(authentication);
    return ResponseEntity.status(201)
        .body(
            idempotency.execute(
                user.getId(),
                "POST /api/groups",
                idemKey,
                r.toString(),
                TravelGroup.class,
                () -> s.create(r.name(), r.description(), user, r.memberIds())));
  }

  @PostMapping("/join")
  public TravelGroup join(
      Authentication authentication,
      @Valid @RequestBody JoinGroupRequest r,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey) {
    com.trip.adaptive.domain.User user = currentUser(authentication);
    return idempotency.execute(
        user.getId(),
        "POST /api/groups/join",
        idemKey,
        r.toString(),
        TravelGroup.class,
        () -> s.join(r.roomCode(), user));
  }

  @GetMapping
  public List<TravelGroup> all(Authentication authentication) {
    return s.forUser(((com.trip.adaptive.domain.User) authentication.getPrincipal()).getId());
  }

  @GetMapping("/{id}")
  public TravelGroup get(@PathVariable Long id, Authentication authentication) {
    return s.requireMember(id, currentUser(authentication));
  }

  @GetMapping("/{id}/members")
  public List<GroupMember> members(@PathVariable Long id, Authentication authentication) {
    s.requireMember(id, currentUser(authentication));
    return s.members(id);
  }

  @PostMapping("/{id}/members")
  public GroupMember add(
      @PathVariable Long id,
      @Valid @RequestBody MemberRequest r,
      Authentication authentication,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey) {
    com.trip.adaptive.domain.User user = currentUser(authentication);
    return idempotency.execute(
        user.getId(),
        "POST /api/groups/" + id + "/members",
        idemKey,
        r.toString(),
        GroupMember.class,
        () -> s.addMember(id, r.userId(), user));
  }

  @PutMapping("/{id}/members/{memberId}/constraint")
  public MemberConstraint constraint(
      @PathVariable Long id,
      @PathVariable Long memberId,
      @Valid @RequestBody ConstraintRequest r,
      Authentication authentication,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey) {
    MemberConstraint c = new MemberConstraint();
    c.setAvailableFrom(r.availableFrom());
    c.setAvailableTo(r.availableTo());
    c.setMaxBudget(r.maxBudget());
    c.setMustVisitPlaces(r.mustVisitPlaces() == null ? new ArrayList<>() : r.mustVisitPlaces());
    c.setFitnessLevel(r.fitnessLevel());
    c.setDietaryNeeds(r.dietaryNeeds() == null ? new ArrayList<>() : r.dietaryNeeds());
    c.setAccessibilityNeeds(
        r.accessibilityNeeds() == null ? new ArrayList<>() : r.accessibilityNeeds());
    com.trip.adaptive.domain.User user = currentUser(authentication);
    return idempotency.execute(
        user.getId(),
        "PUT /api/groups/" + id + "/members/" + memberId + "/constraint",
        idemKey,
        r.toString(),
        MemberConstraint.class,
        () -> s.setConstraint(memberId, c, user));
  }

  @DeleteMapping("/{id}/members/{memberId}")
  public ResponseEntity<Void> remove(
      Authentication authentication,
      @PathVariable Long id,
      @PathVariable Long memberId,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey) {
    com.trip.adaptive.domain.User user = currentUser(authentication);
    idempotency.execute(
        user.getId(),
        "DELETE /api/groups/" + id + "/members/" + memberId,
        idemKey,
        String.valueOf(memberId),
        Boolean.class,
        () -> {
          s.removeMember(id, memberId, user);
          return true;
        });
    return ResponseEntity.noContent().build();
  }

  @PostMapping("/{id}/leave")
  public ResponseEntity<Void> leave(
      Authentication authentication,
      @PathVariable Long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey) {
    com.trip.adaptive.domain.User user = currentUser(authentication);
    idempotency.execute(
        user.getId(),
        "POST /api/groups/" + id + "/leave",
        idemKey,
        String.valueOf(id),
        Boolean.class,
        () -> {
          s.leave(id, user);
          return true;
        });
    return ResponseEntity.noContent().build();
  }

  @DeleteMapping("/{id}")
  public ResponseEntity<Void> disband(
      Authentication authentication,
      @PathVariable Long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey) {
    com.trip.adaptive.domain.User user = currentUser(authentication);
    idempotency.execute(
        user.getId(),
        "DELETE /api/groups/" + id,
        idemKey,
        String.valueOf(id),
        Boolean.class,
        () -> {
          s.disband(id, user);
          return true;
        });
    return ResponseEntity.noContent().build();
  }

  @PutMapping("/{id}/transfer")
  public TravelGroup transfer(
      Authentication authentication,
      @PathVariable Long id,
      @RequestParam Long newOwnerId,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey) {
    com.trip.adaptive.domain.User user = currentUser(authentication);
    return idempotency.execute(
        user.getId(),
        "PUT /api/groups/" + id + "/transfer",
        idemKey,
        String.valueOf(newOwnerId),
        TravelGroup.class,
        () -> s.transferOwner(id, newOwnerId, user));
  }

  private com.trip.adaptive.domain.User currentUser(Authentication authentication) {
    return (com.trip.adaptive.domain.User) authentication.getPrincipal();
  }
}
