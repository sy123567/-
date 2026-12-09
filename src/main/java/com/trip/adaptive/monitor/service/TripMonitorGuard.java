package com.trip.adaptive.monitor.service;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 同一行程的监测流水线串行执行。
 *
 * <p>事件接入与影响评估都会先清理该行程的旧事件再重新落库；两个请求同时跑同一行程时，一方读到的事件 可能已被另一方删除，写 impact_assessment 时就会撞上 event_id
 * 外键。锁必须在事务开启之前获取，因此控制器和队列消费者都是先进入本守卫，再调用带 {@code @Transactional} 的服务方法。
 *
 * <p>多实例使用 Redisson 锁。{@code lock()} 不指定租期，由看门狗续期；业务线程还活着时锁不会因为默认租约到期被别人抢走。Redis
 * 不可用时退回本机锁，单机仍能串行，但挡不住另一台实例。
 */
@Component
public class TripMonitorGuard {
  public static final String KEY_PREFIX = "lock:trip-monitor:";

  private final RedissonClient redisson;
  private final ConcurrentHashMap<Long, ReentrantLock> locks = new ConcurrentHashMap<>();

  public TripMonitorGuard() {
    this(null);
  }

  @Autowired
  public TripMonitorGuard(@Autowired(required = false) RedissonClient redisson) {
    this.redisson = redisson;
  }

  public <T> T runExclusively(Long tripId, Supplier<T> action) {
    if (tripId == null) return action.get();
    if (redisson != null) {
      RLock lock = redisson.getLock(KEY_PREFIX + tripId);
      boolean acquired = false;
      try {
        // 不传 leaseTime：启用看门狗。显式租期会关闭自动续期。
        lock.lock();
        acquired = true;
      } catch (RuntimeException ex) {
        return runLocal(tripId, action);
      }
      try {
        return action.get();
      } finally {
        if (acquired && lock.isHeldByCurrentThread()) {
          lock.unlock();
        }
      }
    }
    return runLocal(tripId, action);
  }

  public void runExclusively(Long tripId, Runnable action) {
    runExclusively(
        tripId,
        () -> {
          action.run();
          return null;
        });
  }

  private <T> T runLocal(Long tripId, Supplier<T> action) {
    ReentrantLock lock = locks.computeIfAbsent(tripId, id -> new ReentrantLock());
    lock.lock();
    try {
      return action.get();
    } finally {
      lock.unlock();
    }
  }
}
