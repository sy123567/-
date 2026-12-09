package com.trip.adaptive.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.trip.adaptive.repository.TravelGuideRepository;
import com.trip.adaptive.support.EmbeddedRedis;

class CacheProtectionTest {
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
    System.out.println("MEASURE embedded-redis-port=" + redisServer.port());
  }

  @AfterAll
  static void stopRedis() {
    if (connectionFactory != null) connectionFactory.destroy();
    if (redisServer != null) redisServer.close();
  }

  @Test
  void jitteredTtlAndNullValueAreStored() {
    ResilientRedisCache cache = cache(Duration.ofMillis(500));
    cache.put("wx:demo", "{\"ok\":true}", Duration.ofSeconds(30));
    Long ttl = redis.getExpire("wx:demo");
    assertThat(ttl).isBetween(30L, 36L);
    cache.putNull("wx:missing");
    assertThat(cache.lookup("wx:missing").status()).isEqualTo(ResilientRedisCache.Status.NULL);
    Long nullTtl = redis.getExpire("wx:missing");
    assertThat(nullTtl).isBetween(60L, 72L);
    System.out.println("MEASURE cache-value-ttl-seconds=" + ttl);
    System.out.println("MEASURE cache-null-ttl-seconds=" + nullTtl);
  }

  @Test
  void onlyOneCallerRebuildsAHotKey() throws Exception {
    ResilientRedisCache cache = cache(Duration.ofMillis(800));
    AtomicInteger loads = new AtomicInteger();
    int threads = 8;
    CountDownLatch ready = new CountDownLatch(threads);
    CountDownLatch go = new CountDownLatch(1);
    CountDownLatch done = new CountDownLatch(threads);
    List<String> results = new ArrayList<>();
    for (int i = 0; i < threads; i++) {
      new Thread(
              () -> {
                ready.countDown();
                try {
                  go.await();
                  String value =
                      cache.resolve(
                          "hot:key",
                          Duration.ofMinutes(5),
                          () -> {
                            loads.incrementAndGet();
                            try {
                              Thread.sleep(80);
                            } catch (InterruptedException ex) {
                              Thread.currentThread().interrupt();
                            }
                            return "fresh";
                          });
                  synchronized (results) {
                    results.add(value);
                  }
                } catch (InterruptedException ex) {
                  Thread.currentThread().interrupt();
                } finally {
                  done.countDown();
                }
              })
          .start();
    }
    ready.await();
    go.countDown();
    done.await();
    assertThat(loads.get()).isEqualTo(1);
    assertThat(results).containsOnly("fresh");
    System.out.println("MEASURE cache-breakdown-loads=" + loads.get() + " threads=" + threads);
  }

  @Test
  void bloomRejectsUnknownGuideIds() {
    TravelGuideRepository guides = mock(TravelGuideRepository.class);
    when(guides.findAllIds()).thenReturn(List.of(1L, 2L, 8L));
    GuideExistenceFilter filter = new GuideExistenceFilter(redis, guides, 1 << 16, 7);
    assertThat(filter.definitelyAbsent(1L)).isFalse();
    assertThat(filter.definitelyAbsent(99L)).isTrue();
    filter.add(99L);
    assertThat(filter.definitelyAbsent(99L)).isFalse();
    System.out.println("MEASURE bloom-absent-99-before-add=true bloom-absent-99-after-add=false");
  }

  private static ResilientRedisCache cache(Duration rebuildWait) {
    return new ResilientRedisCache(redis, 0.2, 60, 5, rebuildWait.toMillis());
  }
}
