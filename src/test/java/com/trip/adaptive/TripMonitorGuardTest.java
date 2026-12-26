package com.trip.adaptive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.trip.adaptive.exception.ApiException;
import com.trip.adaptive.monitor.service.TripMonitorGuard;

@SpringBootTest
class TripMonitorGuardTest {
  @Autowired TripMonitorGuard guard;
  @Autowired JdbcTemplate jdbc;

  @Test
  void sameTripRunsSerially() throws Exception {
    AtomicInteger concurrent = new AtomicInteger();
    AtomicInteger maxConcurrent = new AtomicInteger();
    CountDownLatch done = new CountDownLatch(8);
    for (int i = 0; i < 8; i++) {
      new Thread(
              () ->
                  guard.runExclusively(
                      7L,
                      () -> {
                        maxConcurrent.accumulateAndGet(concurrent.incrementAndGet(), Math::max);
                        try {
                          Thread.sleep(20);
                        } catch (InterruptedException ignored) {
                          Thread.currentThread().interrupt();
                        }
                        concurrent.decrementAndGet();
                        done.countDown();
                      }))
          .start();
    }
    assertThat(done.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    assertThat(maxConcurrent.get()).isEqualTo(1);
  }

  @Test
  void differentTripsRunInParallel() throws Exception {
    CountDownLatch bothInside = new CountDownLatch(2);
    Runnable task =
        () -> {
          bothInside.countDown();
          try {
            assertThat(bothInside.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
          } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
          }
        };
    Thread first = new Thread(() -> guard.runExclusively(1L, task));
    Thread second = new Thread(() -> guard.runExclusively(2L, task));
    first.start();
    second.start();
    first.join();
    second.join();
    assertThat(bothInside.getCount()).isZero();
  }

  @Test
  void acquireTimeoutFailsClosed() throws Exception {
    CountDownLatch held = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    Thread holder =
        new Thread(
            () ->
                guard.runExclusively(
                    99L,
                    () -> {
                      held.countDown();
                      try {
                        release.await();
                      } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                      }
                    }));
    holder.start();
    assertThat(held.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    assertThatThrownBy(() -> guard.runExclusively(99L, () -> "nope"))
        .isInstanceOf(ApiException.class)
        .hasMessageContaining("请稍后重试");
    release.countDown();
    holder.join();
  }

  @Test
  void expiredLeaseCanBeTakenOver() {
    jdbc.update(
        "INSERT INTO trip_monitor_lock (trip_id, owner, fence, expires_at) VALUES (55, 'stale', 1, DATE_SUB(NOW(6), INTERVAL 1 MINUTE))");
    String result = guard.runExclusively(55L, () -> "ok");
    assertThat(result).isEqualTo("ok");
  }

  @Test
  void monitorWriteWithoutLockContextIsRejected() {
    assertThatThrownBy(guard::assertHeld).isInstanceOf(ApiException.class);
  }

  @Test
  void staleHolderCannotWriteAfterLockIsTakenOver() throws Exception {
    CountDownLatch held = new CountDownLatch(1);
    CountDownLatch stolen = new CountDownLatch(1);
    CountDownLatch checked = new CountDownLatch(1);
    Thread holder =
        new Thread(
            () ->
                guard.runExclusively(
                    77L,
                    () -> {
                      held.countDown();
                      try {
                        assertThat(stolen.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                      } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                      }
                      assertThatThrownBy(guard::assertHeld).isInstanceOf(ApiException.class);
                      checked.countDown();
                    }));
    holder.start();
    assertThat(held.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    jdbc.update(
        "UPDATE trip_monitor_lock SET expires_at = DATE_SUB(NOW(6), INTERVAL 1 SECOND) WHERE trip_id = 77");
    String taken = guard.runExclusively(77L, () -> "taken");
    assertThat(taken).isEqualTo("taken");
    stolen.countDown();
    assertThat(checked.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    holder.join();
  }
}
