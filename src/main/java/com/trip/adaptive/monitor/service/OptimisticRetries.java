package com.trip.adaptive.monitor.service;

import java.util.function.Supplier;

import org.springframework.dao.OptimisticLockingFailureException;

/** 乐观锁冲突后重新读取再提交。重试次数用尽则把最后一次冲突抛出去。 */
public final class OptimisticRetries {
  private OptimisticRetries() {}

  public static <T> T run(int maxAttempts, Supplier<T> action) {
    if (maxAttempts < 1) throw new IllegalArgumentException("maxAttempts");
    OptimisticLockingFailureException last = null;
    for (int attempt = 1; attempt <= maxAttempts; attempt++) {
      try {
        return action.get();
      } catch (OptimisticLockingFailureException ex) {
        last = ex;
      }
    }
    throw last;
  }
}
