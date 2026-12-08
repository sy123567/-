package com.trip.adaptive.cache;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import org.springframework.data.redis.connection.RedisStringCommands;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Redis 位图布隆过滤器。只回答“可能存在”或“一定不存在”，用来挡住不存在的 key，避免缓存穿透打到数据库。
 *
 * <p>误判只会让请求继续查库（安全方向）。位一旦置上就不能删除，所以这里只登记确定存在的 id，不登记“确认不存在”。
 */
public class RedisBloomFilter {
  private final StringRedisTemplate redis;
  private final int bitSize;
  private final int hashCount;

  public RedisBloomFilter(StringRedisTemplate redis, int bitSize, int hashCount) {
    if (bitSize <= 0 || hashCount <= 0) throw new IllegalArgumentException("bloom size");
    this.redis = redis;
    this.bitSize = bitSize;
    this.hashCount = hashCount;
  }

  public void add(String filterKey, String item) {
    long[] offsets = offsets(item);
    redis.executePipelined(
        (RedisCallback<Object>)
            connection -> {
              RedisStringCommands strings = connection.stringCommands();
              byte[] key = filterKey.getBytes(StandardCharsets.UTF_8);
              for (long offset : offsets) strings.setBit(key, offset, true);
              return null;
            });
  }

  public boolean mightContain(String filterKey, String item) {
    long[] offsets = offsets(item);
    byte[] key = filterKey.getBytes(StandardCharsets.UTF_8);
    for (long offset : offsets) {
      Boolean bit =
          redis.execute(
              (RedisCallback<Boolean>)
                  connection -> connection.stringCommands().getBit(key, offset));
      if (!Boolean.TRUE.equals(bit)) return false;
    }
    return true;
  }

  long[] offsets(String item) {
    byte[] digest = md5(item == null ? "" : item);
    long h1 = toLong(digest, 0);
    long h2 = toLong(digest, 8);
    if (h2 == 0) h2 = 0x9E3779B97F4A7C15L;
    long[] offsets = new long[hashCount];
    for (int i = 0; i < hashCount; i++) {
      long combined = h1 + (long) i * h2;
      offsets[i] = Long.remainderUnsigned(combined, bitSize);
    }
    return offsets;
  }

  private static byte[] md5(String item) {
    try {
      return MessageDigest.getInstance("MD5").digest(item.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
  }

  private static long toLong(byte[] digest, int offset) {
    long value = 0;
    for (int i = 0; i < 8; i++) value = (value << 8) | (digest[offset + i] & 0xffL);
    return value;
  }
}
