package com.trip.adaptive.cache;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Test;

class TtlJitterTest {
  @Test
  void ttlStaysInsideBasePlusRatioAndIsNotConstant() {
    Duration base = Duration.ofSeconds(60);
    Random random = new Random(7);
    Set<Long> seen = new HashSet<>();
    for (int i = 0; i < 200; i++) {
      long millis = TtlJitter.apply(base, 0.2, random).toMillis();
      assertThat(millis).isBetween(60_000L, 72_000L);
      seen.add(millis);
    }
    assertThat(seen.size()).isGreaterThan(1);
    System.out.println(
        "MEASURE ttl-jitter-distinct="
            + seen.size()
            + " sample="
            + seen.stream().sorted().limit(8).toList());
  }
}
