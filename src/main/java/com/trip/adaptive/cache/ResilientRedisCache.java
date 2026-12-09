package com.trip.adaptive.cache;

import java.time.Duration;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 天气和地图缓存共用的防护：TTL 抖动（雪崩）、短 TTL 空值（穿透）、SETNX 互斥重建（击穿）。
 *
 * <p>Redis 不可用时退回直接加载，不把缓存故障放大成接口故障。
 */
@Component
public class ResilientRedisCache {
  /** 非法 JSON 前缀，上游正常响应不会以 NUL 开头，用来标记“查过但没有”。 */
  public static final String NULL_MARKER = "\u0000nil";

  private static final String LOCK_PREFIX = "lock:cache:";

  private final StringRedisTemplate redis;
  private final double jitterRatio;
  private final Duration nullTtl;
  private final Duration rebuildLockTtl;
  private final Duration rebuildWait;

  public ResilientRedisCache(
      StringRedisTemplate redis,
      @Value("${app.cache.jitter-ratio:0.2}") double jitterRatio,
      @Value("${app.cache.null-ttl-seconds:60}") long nullTtlSeconds,
      @Value("${app.cache.rebuild-lock-seconds:10}") long rebuildLockSeconds,
      @Value("${app.cache.rebuild-wait-millis:300}") long rebuildWaitMillis) {
    this.redis = redis;
    this.jitterRatio = jitterRatio;
    this.nullTtl = Duration.ofSeconds(Math.max(1, nullTtlSeconds));
    this.rebuildLockTtl = Duration.ofSeconds(Math.max(1, rebuildLockSeconds));
    this.rebuildWait = Duration.ofMillis(Math.max(1, rebuildWaitMillis));
  }

  public enum Status {
    MISS,
    HIT,
    NULL
  }

  public record Lookup(Status status, String value) {
    public static Lookup miss() {
      return new Lookup(Status.MISS, null);
    }
  }

  public Lookup lookup(String key) {
    String value = redis.opsForValue().get(key);
    if (value == null) return Lookup.miss();
    if (NULL_MARKER.equals(value)) return new Lookup(Status.NULL, null);
    return new Lookup(Status.HIT, value);
  }

  public void put(String key, String value, Duration ttl) {
    redis.opsForValue().set(key, value, TtlJitter.apply(ttl, jitterRatio));
  }

  public void putNull(String key) {
    redis.opsForValue().set(key, NULL_MARKER, TtlJitter.apply(nullTtl, jitterRatio));
  }

  public Duration nullTtl() {
    return nullTtl;
  }

  public double jitterRatio() {
    return jitterRatio;
  }

  /**
   * 读缓存；未命中时只有抢到 SETNX 的调用方重建，其它调用方等待后复用结果。
   *
   * @param loader 返回要缓存的原文；返回 null 表示确认没有数据，写入短 TTL 空值
   */
  public String resolve(String key, Duration ttl, Supplier<String> loader) {
    try {
      Lookup first = lookup(key);
      if (first.status() == Status.HIT) return first.value();
      if (first.status() == Status.NULL) return null;
    } catch (DataAccessException ex) {
      return loader.get();
    }
    boolean locked = false;
    try {
      locked = tryLock(key);
    } catch (DataAccessException ex) {
      return loader.get();
    }
    if (!locked) {
      Lookup waited = await(key);
      if (waited.status() == Status.HIT) return waited.value();
      if (waited.status() == Status.NULL) return null;
    }
    try {
      try {
        Lookup again = lookup(key);
        if (again.status() == Status.HIT) return again.value();
        if (again.status() == Status.NULL) return null;
      } catch (DataAccessException ignored) {
        // 锁已经拿到，继续加载。
      }
      String loaded = loader.get();
      try {
        if (loaded == null) putNull(key);
        else put(key, loaded, ttl);
      } catch (DataAccessException ignored) {
        // 写缓存失败不影响本次结果。
      }
      return loaded;
    } finally {
      if (locked) unlockQuietly(key);
    }
  }

  boolean tryLock(String key) {
    Boolean acquired = redis.opsForValue().setIfAbsent(LOCK_PREFIX + key, "1", rebuildLockTtl);
    return Boolean.TRUE.equals(acquired);
  }

  void unlockQuietly(String key) {
    try {
      redis.delete(LOCK_PREFIX + key);
    } catch (DataAccessException ignored) {
      // 锁有租约，删不掉也会自己过期。
    }
  }

  private Lookup await(String key) {
    long deadline = System.nanoTime() + rebuildWait.toNanos();
    Lookup last = Lookup.miss();
    while (System.nanoTime() < deadline) {
      try {
        last = lookup(key);
        if (last.status() != Status.MISS) return last;
      } catch (DataAccessException ex) {
        return Lookup.miss();
      }
      try {
        Thread.sleep(20);
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
        return last;
      }
    }
    return last;
  }
}
