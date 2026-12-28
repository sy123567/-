package com.trip.adaptive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.trip.adaptive.domain.Enums;
import com.trip.adaptive.exception.BusinessException;
import com.trip.adaptive.exception.ForbiddenException;
import com.trip.adaptive.monitor.service.TripMonitorGuard;
import com.trip.adaptive.monitor.service.VotingService;
import com.trip.adaptive.repository.AlternativePlanRepository;
import com.trip.adaptive.support.TripFixture;
import com.trip.adaptive.support.TripFixture.Scene;

@SpringBootTest
class PlanStateMachineTest {
  @Autowired TripFixture fixture;
  @Autowired VotingService voting;
  @Autowired AlternativePlanRepository plans;
  @Autowired TripMonitorGuard guard;

  @Test
  void cannotVoteAsAnotherMember() {
    Scene scene = fixture.votingScene();
    voting.start(scene.plan().getId());
    assertThatThrownBy(
            () ->
                voting.vote(
                    scene.plan().getId(),
                    scene.peerMember().getId(),
                    scene.owner().getId(),
                    Enums.VoteChoice.APPROVE,
                    null))
        .isInstanceOf(ForbiddenException.class);
  }

  @Test
  void cannotVoteBeforeVotingStarts() {
    Scene scene = fixture.votingScene();
    assertThatThrownBy(
            () ->
                voting.vote(
                    scene.plan().getId(),
                    scene.ownerMember().getId(),
                    Enums.VoteChoice.APPROVE,
                    null))
        .isInstanceOf(BusinessException.class);
  }

  @Test
  void tallyAppliesOnceAndSecondTallyIsIdempotent() {
    Scene scene = fixture.votingScene();
    voting.start(scene.plan().getId());
    voting.vote(scene.plan().getId(), scene.ownerMember().getId(), Enums.VoteChoice.APPROVE, null);
    voting.vote(scene.plan().getId(), scene.peerMember().getId(), Enums.VoteChoice.APPROVE, null);
    guard.runExclusively(scene.trip().getId(), () -> voting.tally(scene.plan().getId()));
    guard.runExclusively(scene.trip().getId(), () -> voting.tally(scene.plan().getId()));
    assertThat(plans.findById(scene.plan().getId()).orElseThrow().getStatus())
        .isEqualTo(Enums.PlanStatus.ACCEPTED);
  }

  @Test
  void revertRequiresAcceptedPlan() {
    Scene scene = fixture.votingScene();
    assertThatThrownBy(
            () ->
                guard.runExclusively(
                    scene.trip().getId(), () -> voting.revert(scene.plan().getId())))
        .isInstanceOf(BusinessException.class);
  }

  @Test
  void concurrentTallyDoesNotApplyTwice() throws Exception {
    Scene scene = fixture.votingScene();
    voting.start(scene.plan().getId());
    voting.vote(scene.plan().getId(), scene.ownerMember().getId(), Enums.VoteChoice.APPROVE, null);
    voting.vote(scene.plan().getId(), scene.peerMember().getId(), Enums.VoteChoice.APPROVE, null);
    CountDownLatch start = new CountDownLatch(1);
    CountDownLatch done = new CountDownLatch(2);
    AtomicInteger failures = new AtomicInteger();
    Runnable task =
        () -> {
          try {
            start.await();
            guard.runExclusively(scene.trip().getId(), () -> voting.tally(scene.plan().getId()));
          } catch (Exception ex) {
            failures.incrementAndGet();
          } finally {
            done.countDown();
          }
        };
    new Thread(task).start();
    new Thread(task).start();
    start.countDown();
    assertThat(done.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    assertThat(plans.findById(scene.plan().getId()).orElseThrow().getStatus())
        .isEqualTo(Enums.PlanStatus.ACCEPTED);
  }
}
