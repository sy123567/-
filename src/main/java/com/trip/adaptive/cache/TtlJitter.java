package com.trip.adaptive.cache;

import java.time.Duration;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/** 在基础 TTL 上加一段随机量，把同一时刻写入的 key 打散到不同过期点，避免缓存雪崩。 */
public final class TtlJitter {
  private TtlJitter() {}

  public static Duration apply(Duration base, double jitterRatio) {
    return apply(base, jitterRatio, ThreadLocalRandom.current());
  }

  /** 只向后抖动：实际 TTL 落在 {@code [base, base + base * ratio]}。不会比配置的基础 TTL 更短，避免热点提前失效。 */
  public static Duration apply(Duration base, double jitterRatio, Random random) {
    if (base == null || base.isZero() || base.isNegative()) return Duration.ofMillis(1);
    long baseMs = Math.max(1, base.toMillis());
    double ratio = jitterRatio < 0 ? 0 : jitterRatio;
    long spread = (long) Math.floor(baseMs * ratio);
    if (spread <= 0) return Duration.ofMillis(baseMs);
    long extra = random.nextLong(spread + 1);
    return Duration.ofMillis(baseMs + extra);
  }
}
