package com.trip.adaptive.ai;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** Redis Lua 令牌桶。脚本在服务端原子地扣减令牌，避免并发下超发。 */
@Component
public class AiTokenBucket {
  private static final Logger log = LoggerFactory.getLogger(AiTokenBucket.class);

  private final StringRedisTemplate redis;
  private final DefaultRedisScript<List> script;
  private final long capacity;
  private final double refillPerSecond;
  private final MeterRegistry meterRegistry;

  public AiTokenBucket(
      StringRedisTemplate redis,
      @Value("${app.ai.rate-limit.capacity:20}") long capacity,
      @Value("${app.ai.rate-limit.refill-per-second:5}") double refillPerSecond) {
    this(redis, capacity, refillPerSecond, new SimpleMeterRegistry());
  }

  @Autowired
  public AiTokenBucket(
      StringRedisTemplate redis,
      @Value("${app.ai.rate-limit.capacity:20}") long capacity,
      @Value("${app.ai.rate-limit.refill-per-second:5}") double refillPerSecond,
      MeterRegistry meterRegistry) {
    this.redis = redis;
    this.capacity = Math.max(1, capacity);
    this.refillPerSecond = Math.max(0, refillPerSecond);
    this.meterRegistry = meterRegistry;
    DefaultRedisScript<List> lua = new DefaultRedisScript<>();
    lua.setScriptSource(new ResourceScriptSource(new ClassPathResource("redis/token-bucket.lua")));
    lua.setResultType(List.class);
    this.script = lua;
  }

  public long capacity() {
    return capacity;
  }

  /**
   * @return true 表示拿到了 1 个令牌
   */
  @SuppressWarnings("unchecked")
  public boolean tryAcquire(String owner) {
    long ttlSeconds =
        Math.max(60, (long) Math.ceil((capacity / Math.max(refillPerSecond, 0.001)) + 30));
    List<Object> result =
        redis.execute(
            script,
            List.of("rl:ai:" + owner),
            Long.toString(capacity),
            Double.toString(refillPerSecond),
            "1",
            Long.toString(ttlSeconds));
    if (result == null || result.isEmpty() || result.get(0) == null) {
      // 脚本无返回属于异常情况：保持放行避免把助手打挂，但必须计数并记日志，
      // 否则这种无声多放会在压测里表现为“实测放行数高于容量 + 补充速率 × 时间”。
      meterRegistry.counter("ai.bucket.tryAcquire", "result", "failopen.null").increment();
      log.warn("令牌桶脚本无返回，放行 owner={}", owner);
      return true;
    }
    boolean allowed = Long.parseLong(result.get(0).toString()) == 1L;
    meterRegistry
        .counter("ai.bucket.tryAcquire", "result", allowed ? "allowed" : "rejected")
        .increment();
    return allowed;
  }
}
