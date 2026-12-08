package com.trip.adaptive.ai;

import static org.assertj.core.api.Assertions.assertThat;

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
}
