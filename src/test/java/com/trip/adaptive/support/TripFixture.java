package com.trip.adaptive.support;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.trip.adaptive.domain.AlternativePlan;
import com.trip.adaptive.domain.Enums;
import com.trip.adaptive.domain.GroupMember;
import com.trip.adaptive.domain.TravelGroup;
import com.trip.adaptive.domain.Trip;
import com.trip.adaptive.domain.User;
import com.trip.adaptive.repository.AlternativePlanRepository;
import com.trip.adaptive.repository.GroupMemberRepository;
import com.trip.adaptive.repository.TravelGroupRepository;
import com.trip.adaptive.repository.TripRepository;
import com.trip.adaptive.repository.UserRepository;

@Component
public class TripFixture {
  private final UserRepository users;
  private final TravelGroupRepository groups;
  private final GroupMemberRepository members;
  private final TripRepository trips;
  private final AlternativePlanRepository plans;

  public TripFixture(
      UserRepository users,
      TravelGroupRepository groups,
      GroupMemberRepository members,
      TripRepository trips,
      AlternativePlanRepository plans) {
    this.users = users;
    this.groups = groups;
    this.members = members;
    this.trips = trips;
    this.plans = plans;
  }

  @Transactional
  public Scene votingScene() {
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    User owner = users.save(new User("owner-" + suffix, suffix + "@example.com", "hash", null));
    User peer = users.save(new User("peer-" + suffix, "p" + suffix + "@example.com", "hash", null));
    TravelGroup group = new TravelGroup("g-" + suffix, "d", owner);
    group.setRoomCode(suffix.substring(0, 7).toUpperCase());
    group = groups.save(group);
    GroupMember ownerMember = members.save(new GroupMember(group, owner, Enums.MemberRole.OWNER));
    GroupMember peerMember = members.save(new GroupMember(group, peer, Enums.MemberRole.MEMBER));
    group.getMembers().add(ownerMember);
    group.getMembers().add(peerMember);
    Trip trip = new Trip();
    trip.setGroup(group);
    trip.setTitle("trip-" + suffix);
    trip.setStartDate(LocalDate.now());
    trip.setEndDate(LocalDate.now().plusDays(2));
    trip.setStatus(Enums.TripStatus.PLANNED);
    trip = trips.save(trip);
    AlternativePlan plan = new AlternativePlan();
    plan.setTrip(trip);
    plan.setTitle("plan-" + suffix);
    plan.setStrategy(Enums.ReplanStrategy.MIN_CHANGE);
    plan.setStatus(Enums.PlanStatus.PROPOSED);
    plan.setExtraCost(BigDecimal.ZERO);
    plan = plans.save(plan);
    return new Scene(owner, peer, ownerMember, peerMember, trip, plan);
  }

  public record Scene(
      User owner,
      User peer,
      GroupMember ownerMember,
      GroupMember peerMember,
      Trip trip,
      AlternativePlan plan) {}
}
