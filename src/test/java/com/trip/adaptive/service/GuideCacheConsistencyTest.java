package com.trip.adaptive.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.trip.adaptive.domain.TravelGuide;
import com.trip.adaptive.repository.GuideCommentRepository;
import com.trip.adaptive.support.EmbeddedRedis;

class GuideCacheConsistencyTest {
  private static EmbeddedRedis redisServer;
  private static LettuceConnectionFactory connectionFactory;
  private static StringRedisTemplate redis;

  @BeforeAll
  static void startRedis() {
    redisServer = EmbeddedRedis.start();
    RedisStandaloneConfiguration configuration =
        new RedisStandaloneConfiguration("127.0.0.1", redisServer.port());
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
  void updateDeletesCacheThenDelayedDeleteRemovesAStaleRefill() throws Exception {
    GuideStatsPersistenceService persistence = mock(GuideStatsPersistenceService.class);
    GuideEngagementService engagement =
        new GuideEngagementService(redis, mock(GuideCommentRepository.class), persistence, 80);
    redis.opsForValue().set("guide:saves:4", "1");
    TravelGuide guide = new TravelGuide();
    org.springframework.test.util.ReflectionTestUtils.setField(guide, "id", 4L);
    guide.getSavedBy().addAll(Set.of(10L, 11L, 12L));

    int count = engagement.adjustSaves(guide, 1);

    assertThat(count).isEqualTo(3);
    verify(persistence).persistSaves(4L, 3);
    assertThat(redis.opsForValue().get("guide:saves:4")).isNull();
    redis.opsForValue().set("guide:saves:4", "1");
    Thread.sleep(200);
    assertThat(redis.opsForValue().get("guide:saves:4")).isNull();
    assertThat(engagement.saveCount(guide)).isEqualTo(3);
    System.out.println(
        "MEASURE guide-cache-after-double-delete=miss refilled=" + engagement.saveCount(guide));
  }
}
