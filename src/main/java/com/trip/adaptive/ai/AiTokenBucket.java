package com.trip.adaptive.ai;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Component;

/** Redis Lua 令牌桶。脚本在服务端原子地扣减令牌，避免并发下超发。 */
@Component
public class AiTokenBucket {
  private final StringRedisTemplate redis;
  private final DefaultRedisScript<List> script;
  private final long capacity;
  private final double refillPerSecond;

  public AiTokenBucket(
      StringRedisTemplate redis,
      @Value("${app.ai.rate-limit.capacity:20}") long capacity,
      @Value("${app.ai.rate-limit.refill-per-second:5}") double refillPerSecond) {
    this.redis = redis;
    this.capacity = Math.max(1, capacity);
    this.refillPerSecond = Math.max(0, refillPerSecond);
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
            Long.toString(System.currentTimeMillis()),
            "1",
            Long.toString(ttlSeconds));
    if (result == null || result.isEmpty() || result.get(0) == null) return true;
    return Long.parseLong(result.get(0).toString()) == 1L;
  }
}
