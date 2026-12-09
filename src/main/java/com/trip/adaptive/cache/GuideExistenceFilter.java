package com.trip.adaptive.cache;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.trip.adaptive.repository.TravelGuideRepository;

/**
 * 攻略 id 是有限集合，适合布隆过滤器：一定不存在的 id 直接拒绝，不再打 Redis 和数据库。
 *
 * <p>地图/天气缓存的 key 是开放的（任意地址、任意坐标），无法预热“全部合法 key”，那些缓存用短 TTL 空值挡住穿透。
 */
@Component
public class GuideExistenceFilter {
  static final String FILTER_KEY = "bloom:guide-ids";
  static final String READY_KEY = "bloom:guide-ids:ready";

  private final RedisBloomFilter bloom;
  private final StringRedisTemplate redis;
  private final TravelGuideRepository guides;

  public GuideExistenceFilter(
      StringRedisTemplate redis,
      TravelGuideRepository guides,
      @Value("${app.cache.bloom-bits:1048576}") int bitSize,
      @Value("${app.cache.bloom-hashes:7}") int hashCount) {
    this.redis = redis;
    this.guides = guides;
    this.bloom = new RedisBloomFilter(redis, bitSize, hashCount);
  }

  /** Redis 不可用或过滤器还没装好时返回 false，调用方继续查库。 */
  public boolean definitelyAbsent(Long id) {
    if (id == null) return true;
    try {
      if (!ensureReady()) return false;
      return !bloom.mightContain(FILTER_KEY, Long.toString(id));
    } catch (DataAccessException ex) {
      return false;
    }
  }

  public void add(Long id) {
    if (id == null) return;
    try {
      bloom.add(FILTER_KEY, Long.toString(id));
      redis.opsForValue().set(READY_KEY, "1");
    } catch (DataAccessException ignored) {
      // 漏登记只会让下一次请求落到数据库，不会把存在的攻略判成不存在。
    }
  }

  private boolean ensureReady() {
    if ("1".equals(redis.opsForValue().get(READY_KEY))) return true;
    synchronized (this) {
      if ("1".equals(redis.opsForValue().get(READY_KEY))) return true;
      for (Long id : guides.findAllIds()) bloom.add(FILTER_KEY, Long.toString(id));
      redis.opsForValue().set(READY_KEY, "1");
      return true;
    }
  }
}
