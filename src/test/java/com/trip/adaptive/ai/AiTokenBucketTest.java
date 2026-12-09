package com.trip.adaptive.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.trip.adaptive.support.EmbeddedRedis;

class AiTokenBucketTest {
  private static EmbeddedRedis redisServer;
  private static LettuceConnectionFactory connectionFactory;
  private static StringRedisTemplate redis;

  @BeforeAll
  static void startRedis() {
    redisServer = EmbeddedRedis.start();
    RedisStandaloneConfiguration configuration =
        new RedisStandaloneConfiguration(EmbeddedRedis.HOST, redisServer.port());
    connectionFactory = new LettuceConnectionFactory(configuration);
    connectionFactory.afterPropertiesSet();
    redis = new StringRedisTemplate(connectionFactory);
    redis.afterPropertiesSet();
  }

  @AfterAll
  static void stopRedis() {
    if (connectionFactory != null) connectionFactory.destroy();
    if (redisServer != null) redisServer.close();
  }

  @Test
  void bucketRejectsOnceCapacityIsSpent() {
    AiTokenBucket bucket = new AiTokenBucket(redis, 3, 0);
    int allowed = 0;
    int rejected = 0;
    for (int i = 0; i < 5; i++) {
      if (bucket.tryAcquire("assistant-test")) allowed++;
      else rejected++;
    }
    assertThat(allowed).isEqualTo(3);
    assertThat(rejected).isEqualTo(2);
    System.out.println(
        "MEASURE token-bucket capacity=3 allowed=" + allowed + " rejected=" + rejected);
  }

  @Test
  void steadyRefillRateMatchesConfiguration() {
    // 容量 5、每秒补充 5：跑约 2.2 秒，理论放行约 5 + 5 × 2.2 = 16 次。
    // 断言放行数落在理论值附近，防止补充速率被改错（比如把毫秒当秒用）后悄悄超发。
    AiTokenBucket bucket = new AiTokenBucket(redis, 5, 5);
    long start = System.currentTimeMillis();
    long deadline = start + 2200;
    int allowed = 0;
    int total = 0;
    while (System.currentTimeMillis() < deadline) {
      total++;
      if (bucket.tryAcquire("refill-test")) allowed++;
    }
    double elapsedSeconds = (System.currentTimeMillis() - start) / 1000.0;
    System.out.println(
        "MEASURE token-bucket refill capacity=5 refill=5/s elapsed="
            + elapsedSeconds
            + "s calls="
            + total
            + " allowed="
            + allowed);
    assertThat(allowed).isBetween(13, 19);
  }

  @Test
  void concurrentCallsDoNotOverAdmit() throws Exception {
    // 并发回归：16 线程同时压桶约 3 秒，容量 20、补充 5/秒，理论放行上限约 20 + 5×3 = 35。
    // 旧实现用客户端时间戳算补充：并发下各线程的 now 到达 Redis 时乱序，ts 来回倒退，
    // 同一段时间被重复计入补充，实测放行会比理论值多 50% 以上。
    // 现在改用 Redis 服务端时间（TIME），理应不再超发；上限 50 是留给调度的余量。
    AiTokenBucket bucket = new AiTokenBucket(redis, 20, 5);
    int threads = 16;
    long durationMs = 3000;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    AtomicInteger allowed = new AtomicInteger();
    AtomicInteger total = new AtomicInteger();
    long start = System.currentTimeMillis();
    long deadline = start + durationMs;
    List<Future<?>> futures = new ArrayList<>();
    for (int i = 0; i < threads; i++) {
      futures.add(
          pool.submit(
              () -> {
                while (System.currentTimeMillis() < deadline) {
                  total.incrementAndGet();
                  if (bucket.tryAcquire("concurrent-test")) allowed.incrementAndGet();
                }
                return null;
              }));
    }
    for (Future<?> f : futures) f.get(30, TimeUnit.SECONDS);
    pool.shutdown();
    double elapsedSeconds = (System.currentTimeMillis() - start) / 1000.0;
    System.out.println(
        "MEASURE token-bucket concurrent capacity=20 refill=5/s elapsed="
            + elapsedSeconds
            + "s calls="
            + total.get()
            + " allowed="
            + allowed.get());
    assertThat(allowed.get()).isGreaterThanOrEqualTo(20);
    assertThat(allowed.get()).isLessThanOrEqualTo(50);
  }
}
