package com.trip.adaptive;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.trip.adaptive.monitor.service.TripMonitorGuard;
import com.trip.adaptive.support.TripFixture;
import com.trip.adaptive.support.TripFixture.Scene;

@SpringBootTest
class TripMonitorFenceWriteTest {
  @Autowired TripMonitorGuard guard;
  @Autowired TripFixture fixture;
  @Autowired JdbcTemplate jdbc;
  @Autowired PlatformTransactionManager transactionManager;

  @Test
  void staleHolderWriteRollsBackAfterTakeover() throws Exception {
    Scene scene = fixture.votingScene();
    Long tripId = scene.trip().getId();
    String marker = "fence-" + tripId;
    CountDownLatch written = new CountDownLatch(1);
    CountDownLatch stolen = new CountDownLatch(1);
    AtomicReference<String> outcome = new AtomicReference<>();
    TransactionTemplate tx = new TransactionTemplate(transactionManager);

    Thread holder =
        new Thread(
            () -> {
              try {
                guard.runExclusively(
                    tripId,
                    () ->
                        tx.execute(
                            status -> {
                              guard.assertHeld();
                              jdbc.update("UPDATE trip SET title = ? WHERE id = ?", marker, tripId);
                              written.countDown();
                              try {
                                stolen.await();
                              } catch (InterruptedException ex) {
                                Thread.currentThread().interrupt();
                              }
                              return null;
                            }));
                outcome.set("committed");
              } catch (RuntimeException ex) {
                outcome.set("rolled-back");
              }
            });
    holder.start();
    assertThat(written.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    jdbc.update(
        "UPDATE trip_monitor_lock SET expires_at = DATE_SUB(NOW(6), INTERVAL 1 SECOND) WHERE trip_id = ?",
        tripId);
    guard.runExclusively(tripId, () -> "taken");
    stolen.countDown();
    holder.join();

    assertThat(outcome.get()).isEqualTo("rolled-back");
    String title = jdbc.queryForObject("SELECT title FROM trip WHERE id = ?", String.class, tripId);
    assertThat(title).isEqualTo(scene.trip().getTitle());
  }
}
