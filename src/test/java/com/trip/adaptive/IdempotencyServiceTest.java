package com.trip.adaptive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.trip.adaptive.domain.User;
import com.trip.adaptive.exception.ApiException;
import com.trip.adaptive.repository.UserRepository;
import com.trip.adaptive.service.IdempotencyService;

@SpringBootTest
class IdempotencyServiceTest {
  @Autowired IdempotencyService idempotency;
  @Autowired UserRepository users;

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
  void expiredLeaseCanBeTakenOverAndLateOwnerCannotOverwrite() throws Exception {
    User user =
        users.save(new User("idem3", "idem3-" + System.nanoTime() + "@example.com", "hash", null));
    Thread slow =
        new Thread(
            () ->
                idempotency.execute(
                    user.getId(),
                    "POST /demo",
                    "key-3",
                    "body",
                    String.class,
                    () -> {
                      try {
                        Thread.sleep(2500);
                      } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                      }
                      return "late";
                    }));
    slow.start();
    Thread.sleep(2200);
    String taken =
        idempotency.execute(
            user.getId(), "POST /demo", "key-3", "body", String.class, () -> "takeover");
    slow.join();
    assertThat(taken).isEqualTo("takeover");
    String replay =
        idempotency.execute(
            user.getId(), "POST /demo", "key-3", "body", String.class, () -> "again");
    assertThat(replay).isEqualTo("takeover");
  }
}
