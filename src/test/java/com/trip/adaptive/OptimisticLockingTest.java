package com.trip.adaptive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.math.BigDecimal;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.trip.adaptive.domain.AlternativePlan;
import com.trip.adaptive.domain.Enums;
import com.trip.adaptive.domain.TravelGroup;
import com.trip.adaptive.domain.Trip;
import com.trip.adaptive.domain.User;
import com.trip.adaptive.monitor.service.OptimisticRetries;
import com.trip.adaptive.monitor.service.VotingService;
import com.trip.adaptive.repository.AlternativePlanRepository;
import com.trip.adaptive.repository.TravelGroupRepository;
import com.trip.adaptive.repository.TripRepository;
import com.trip.adaptive.repository.UserRepository;

@SpringBootTest
class OptimisticLockingTest {
  @Autowired AlternativePlanRepository plans;
  @Autowired TripRepository trips;
  @Autowired TravelGroupRepository groups;
  @Autowired UserRepository users;
  @Autowired PlatformTransactionManager transactions;
  @Autowired VotingService voting;

  @Test
  void conflictIsDetectedAndRetryAppliesBothIncrements() throws Exception {
    AlternativePlan plan = savedPlan();
    TransactionTemplate tx = new TransactionTemplate(transactions);
    AlternativePlan first = plans.findById(plan.getId()).orElseThrow();
    AlternativePlan stale = plans.findById(plan.getId()).orElseThrow();
    first.setSummary("first");
    plans.saveAndFlush(first);
    stale.setSummary("stale");
    Throwable conflict = catchThrowable(() -> plans.saveAndFlush(stale));
    assertThat(conflict).isInstanceOf(OptimisticLockingFailureException.class);
    System.out.println("MEASURE optimistic-conflict=" + conflict.getClass().getName());

    CyclicBarrier barrier = new CyclicBarrier(2);
    AtomicInteger conflicts = new AtomicInteger();
    AtomicReference<Exception> failure = new AtomicReference<>();
    Runnable increment =
        () -> {
          try {
            barrier.await(5, java.util.concurrent.TimeUnit.SECONDS);
            try {
              tx.execute(
                  status -> {
                    AlternativePlan current = plans.findById(plan.getId()).orElseThrow();
                    try {
                      barrier.await(5, java.util.concurrent.TimeUnit.SECONDS);
                    } catch (Exception ex) {
                      throw new IllegalStateException(ex);
                    }
                    current.setExtraDelayMinutes(current.getExtraDelayMinutes() + 1);
                    plans.saveAndFlush(current);
                    return null;
                  });
            } catch (OptimisticLockingFailureException ex) {
              conflicts.incrementAndGet();
              OptimisticRetries.run(
                  3,
                  () ->
                      tx.execute(
                          status -> {
                            AlternativePlan current = plans.findById(plan.getId()).orElseThrow();
                            current.setExtraDelayMinutes(current.getExtraDelayMinutes() + 1);
                            plans.saveAndFlush(current);
                            return null;
                          }));
            }
          } catch (Exception ex) {
            failure.compareAndSet(null, ex);
          }
        };
    Thread left = new Thread(increment);
    Thread right = new Thread(increment);
    left.start();
    right.start();
    left.join();
    right.join();
    assertThat(failure.get()).isNull();

    AlternativePlan reloaded = plans.findById(plan.getId()).orElseThrow();
    assertThat(reloaded.getExtraDelayMinutes()).isEqualTo(2);
    assertThat(conflicts.get()).isGreaterThanOrEqualTo(1);
    AlternativePlan started = voting.start(plan.getId());
    assertThat(started.getStatus()).isEqualTo(Enums.PlanStatus.VOTING);
    System.out.println(
        "MEASURE optimistic-conflicts="
            + conflicts.get()
            + " delay="
            + reloaded.getExtraDelayMinutes()
            + " version="
            + plans.findById(plan.getId()).orElseThrow().getVersion());
  }

  private AlternativePlan savedPlan() {
    String suffix = Long.toString(System.nanoTime());
    User user = users.save(new User("乐观锁", "opt-" + suffix + "@example.com", "pw", ""));
    TravelGroup group = new TravelGroup("组" + suffix, "", user);
    group.setRoomCode(suffix.substring(suffix.length() - 7));
    group = groups.save(group);
    Trip trip = new Trip();
    trip.setGroup(group);
    trip.setTitle("行程");
    trip.setStatus(Enums.TripStatus.PLANNED);
    trip = trips.save(trip);
    AlternativePlan plan = new AlternativePlan();
    plan.setTrip(trip);
    plan.setTitle("方案");
    plan.setStrategy(Enums.ReplanStrategy.MIN_DELAY);
    plan.setStatus(Enums.PlanStatus.PROPOSED);
    plan.setExtraCost(BigDecimal.ZERO);
    plan.setExtraDelayMinutes(0);
    return plans.saveAndFlush(plan);
  }
}
