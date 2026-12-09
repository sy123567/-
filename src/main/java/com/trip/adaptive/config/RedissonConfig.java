package com.trip.adaptive.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RedissonConfig {
  @Bean(destroyMethod = "shutdown")
  public RedissonClient redissonClient(
      @Value("${spring.data.redis.host:localhost}") String host,
      @Value("${spring.data.redis.port:6379}") int port,
      @Value("${app.lock.watchdog-timeout-ms:30000}") long watchdogTimeoutMs) {
    Config config = new Config();
    // 懒连接：测试和本地没有 Redis 时，上下文仍能起来；第一次加锁才连。
    config.setLazyInitialization(true);
    // lock() 不传租期时由看门狗按这个间隔续期。显式 lease 会关掉看门狗。
    config.setLockWatchdogTimeout(watchdogTimeoutMs);
    config
        .useSingleServer()
        .setAddress("redis://" + host + ":" + port)
        .setTimeout(2000)
        .setConnectTimeout(2000)
        .setRetryAttempts(1)
        .setRetryInterval(200);
    return Redisson.create(config);
  }
}
