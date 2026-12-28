package com.trip.adaptive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.trip.adaptive.domain.User;
import com.trip.adaptive.exception.ApiException;
import com.trip.adaptive.repository.UserRepository;
import com.trip.adaptive.service.IdempotencyService;

@SpringBootTest
class IdempotencyServiceTest {
  @Autowired IdempotencyService idempotency;
  @Autowired UserRepository users;
  @Autowired JdbcTemplate jdbc;

  @Test
  void sameKeyReplaysCompletedResult() {
    User user =
        users.save(new User("idem", "idem-" + System.nanoTime() + "@example.com", "hash", null));
    AtomicInteger runs = new AtomicInteger();
    String first =
        idempotency.execute(
            user.getId(),
            "POST /demo",
            "key-1",
            "{\"a\":1}",
            String.class,
            () -> {
              runs.incrementAndGet();
              return "ok";
            });
    String second =
        idempotency.execute(
            user.getId(),
            "POST /demo",
            "key-1",
            "{\"a\":1}",
            String.class,
            () -> {
              runs.incrementAndGet();
              return "other";
            });
    assertThat(first).isEqualTo("ok");
    assertThat(second).isEqualTo("ok");
    assertThat(runs.get()).isEqualTo(1);
  }

  @Test
  void reusedKeyWithDifferentBodyConflicts() {
    User user =
        users.save(new User("idem2", "idem2-" + System.nanoTime() + "@example.com", "hash", null));
    idempotency.execute(user.getId(), "POST /demo", "key-2", "one", String.class, () -> "ok");
    assertThatThrownBy(
            () ->
                idempotency.execute(
                    user.getId(), "POST /demo", "key-2", "two", String.class, () -> "ok"))
        .isInstanceOf(ApiException.class);
  }

  @Test
  void takeoverWinsAndLateOwnerCannotOverwriteCompletedResult() throws Exception {
    User user =
        users.save(new User("idem3", "idem3-" + System.nanoTime() + "@example.com", "hash", null));
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch releaseLate = new CountDownLatch(1);
    AtomicReference<String> lateOutcome = new AtomicReference<>();
    String lateEmail = "late-" + System.nanoTime() + "@example.com";
    Thread slow =
        new Thread(
            () -> {
              try {
                idempotency.execute(
                    user.getId(),
                    "POST /demo",
                    "key-3",
                    "body",
                    String.class,
                    () -> {
                      entered.countDown();
                      try {
                        releaseLate.await();
                      } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                      }
                      users.save(new User("late", lateEmail, "hash", null));
                      return "late";
                    });
                lateOutcome.set("completed");
              } catch (RuntimeException ex) {
                lateOutcome.set("rejected");
              }
            });
    slow.start();
    assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    jdbc.update(
        "UPDATE idempotency_record SET lease_until = DATE_SUB(NOW(6), INTERVAL 1 SECOND)"
            + " WHERE user_id = ? AND idem_key = 'key-3'",
        user.getId());
    String taken =
        idempotency.execute(
            user.getId(),
            "POST /demo",
            "key-3",
            "body",
            String.class,
            () -> {
              users.save(
                  new User("takeover", "take-" + System.nanoTime() + "@example.com", "hash", null));
              return "takeover";
            });
    releaseLate.countDown();
    slow.join();
    assertThat(taken).isEqualTo("takeover");
    assertThat(lateOutcome.get()).isEqualTo("rejected");
    assertThat(users.findByEmail(lateEmail)).isEmpty();
    String replay =
        idempotency.execute(
            user.getId(), "POST /demo", "key-3", "body", String.class, () -> "again");
    assertThat(replay).isEqualTo("takeover");
  }
}
