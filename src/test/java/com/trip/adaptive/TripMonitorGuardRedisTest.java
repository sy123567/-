package com.trip.adaptive;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.redisson.Redisson;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;

import com.trip.adaptive.monitor.service.TripMonitorGuard;
import com.trip.adaptive.support.EmbeddedRedis;

class TripMonitorGuardRedisTest {
  private static EmbeddedRedis redisServer;
  private static RedissonClient first;
  private static RedissonClient second;

  @BeforeAll
  static void start() {
    redisServer = EmbeddedRedis.start();
    first = client();
    second = client();
    System.out.println("MEASURE redisson-redis=" + redisServer.address());
  }

  @AfterAll
  static void stop() {
    if (first != null) first.shutdown();
    if (second != null) second.shutdown();
    if (redisServer != null) redisServer.close();
  }

  @Test
  void twoClientsExcludeEachOtherOnTheSameTrip() throws Exception {
    TripMonitorGuard left = new TripMonitorGuard(first);
    TripMonitorGuard right = new TripMonitorGuard(second);
    AtomicInteger concurrent = new AtomicInteger();
    AtomicInteger maxConcurrent = new AtomicInteger();
    CountDownLatch done = new CountDownLatch(2);
    Runnable work =
        () -> {
          maxConcurrent.accumulateAndGet(concurrent.incrementAndGet(), Math::max);
          try {
            Thread.sleep(80);
          } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
          }
          concurrent.decrementAndGet();
          done.countDown();
        };
    Thread a = new Thread(() -> left.runExclusively(7L, work));
    Thread b = new Thread(() -> right.runExclusively(7L, work));
    a.start();
    b.start();
    assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
    a.join();
    b.join();
    assertThat(maxConcurrent.get()).isEqualTo(1);
    System.out.println("MEASURE distributed-lock-max-concurrent=" + maxConcurrent.get());
  }

  @Test
  void watchdogKeepsTheLockPastTheLease() throws Exception {
    RLock held = first.getLock(TripMonitorGuard.KEY_PREFIX + 42);
    held.lock();
    long started = System.nanoTime();
    try {
      Thread.sleep(4000);
      RLock other = second.getLock(TripMonitorGuard.KEY_PREFIX + 42);
      boolean acquired = other.tryLock(100, TimeUnit.MILLISECONDS);
      long elapsedMs = (System.nanoTime() - started) / 1_000_000;
      assertThat(acquired).isFalse();
      System.out.println(
          "MEASURE watchdog-lease-ms=3000 still-held-after-ms="
              + elapsedMs
              + " other-acquired="
              + acquired);
    } finally {
      if (held.isHeldByCurrentThread()) held.unlock();
    }
  }

  private static RedissonClient client() {
    Config config = new Config();
    config.setLockWatchdogTimeout(3000);
    config.useSingleServer().setAddress(redisServer.address()).setTimeout(2000);
    return Redisson.create(config);
  }
}
