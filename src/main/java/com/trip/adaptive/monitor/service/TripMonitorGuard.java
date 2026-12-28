package com.trip.adaptive.monitor.service;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.trip.adaptive.exception.ApiException;

/**
 * 同一行程的监测流水线跨实例互斥。锁落在数据库租约表上，获取失败或超时直接拒绝请求，不会退回单机锁。
 *
 * <p>监测写库必须带着持锁上下文。提交前在同一事务里对锁行 {@code FOR UPDATE}，核对 owner、fence 且租约未过期；失败则回滚业务写入。
 */
@Component
public class TripMonitorGuard {
  private static final Logger log = LoggerFactory.getLogger(TripMonitorGuard.class);
  private static final ThreadLocal<Hold> CURRENT = new ThreadLocal<>();
  private static final ThreadLocal<Boolean> COMMIT_CHECK = new ThreadLocal<>();

  private final JdbcTemplate jdbc;
  private final long acquireTimeoutMs;
  private final long leaseMs;
  private final ScheduledExecutorService renewer =
      Executors.newSingleThreadScheduledExecutor(
          runnable -> {
            Thread thread = new Thread(runnable, "trip-monitor-lock-renew");
            thread.setDaemon(true);
            return thread;
          });

  public TripMonitorGuard(
      JdbcTemplate jdbc,
      @Value("${app.lock.acquire-timeout-ms:15000}") long acquireTimeoutMs,
      @Value("${app.lock.lease-ms:120000}") long leaseMs) {
    this.jdbc = jdbc;
    this.acquireTimeoutMs = Math.max(200, acquireTimeoutMs);
    this.leaseMs = Math.max(1000, leaseMs);
  }

  public <T> T runExclusively(Long tripId, Supplier<T> action) {
    if (tripId == null) return action.get();
    String owner = UUID.randomUUID().toString();
    long fence = acquire(tripId, owner);
    Hold hold = new Hold(tripId, owner, fence);
    CURRENT.set(hold);
    ScheduledFuture<?> renewal =
        renewer.scheduleAtFixedRate(
            () -> renew(hold),
            Math.max(200, leaseMs / 3),
            Math.max(200, leaseMs / 3),
            TimeUnit.MILLISECONDS);
    try {
      return action.get();
    } finally {
      renewal.cancel(false);
      CURRENT.remove();
      COMMIT_CHECK.remove();
      release(tripId, owner, fence);
    }
  }

  public void runExclusively(Long tripId, Runnable action) {
    runExclusively(
        tripId,
        () -> {
          action.run();
          return null;
        });
  }

  public void assertHeld() {
    Hold hold = CURRENT.get();
    if (hold == null) {
      throw new ApiException(HttpStatus.CONFLICT, "LOCK_REQUIRED", "监测写入必须先持有行程锁");
    }
    verify(hold, false);
    registerCommitCheck(hold);
  }

  private void registerCommitCheck(Hold hold) {
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      return;
    }
    if (Boolean.TRUE.equals(COMMIT_CHECK.get())) {
      return;
    }
    COMMIT_CHECK.set(true);
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void beforeCommit(boolean readOnly) {
            verify(hold, true);
          }

          @Override
          public void afterCompletion(int status) {
            COMMIT_CHECK.remove();
          }
        });
  }

  private void verify(Hold hold, boolean forUpdate) {
    String sql =
        "SELECT owner FROM trip_monitor_lock WHERE trip_id = ? AND owner = ? AND fence = ?"
            + " AND expires_at > NOW(6)"
            + (forUpdate ? " FOR UPDATE" : "");
    String owner =
        jdbc.query(
            sql, rs -> rs.next() ? rs.getString(1) : null, hold.tripId, hold.owner, hold.fence);
    if (owner == null) {
      throw new ApiException(HttpStatus.CONFLICT, "LOCK_LOST", "行程监测锁已失效，本次写入已放弃");
    }
  }

  private long acquire(Long tripId, String owner) {
    long deadline = System.currentTimeMillis() + acquireTimeoutMs;
    while (true) {
      try {
        Long fence = tryAcquire(tripId, owner);
        if (fence != null) return fence;
      } catch (DataAccessException ex) {
        log.error("trip monitor lock store unavailable tripId={}", tripId, ex);
        throw new ApiException(
            HttpStatus.SERVICE_UNAVAILABLE, "LOCK_UNAVAILABLE", "行程监测锁不可用，请稍后重试");
      }
      if (System.currentTimeMillis() >= deadline) {
        throw new ApiException(HttpStatus.CONFLICT, "LOCK_TIMEOUT", "该行程正在监测或重建，请稍后重试");
      }
      try {
        Thread.sleep(40);
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
        throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "LOCK_INTERRUPTED", "等待行程监测锁被中断");
      }
    }
  }

  Long tryAcquire(Long tripId, String owner) {
    LocalDateTime expires = LocalDateTime.now().plusNanos(leaseMs * 1_000_000);
    jdbc.update(
        "INSERT INTO trip_monitor_lock (trip_id, owner, fence, expires_at) VALUES (?, ?, 1, ?) "
            + "ON DUPLICATE KEY UPDATE "
            + "fence = IF(expires_at < NOW(6), fence + 1, fence), "
            + "owner = IF(expires_at < NOW(6) OR owner = VALUES(owner), VALUES(owner), owner), "
            + "expires_at = IF(expires_at < NOW(6) OR owner = VALUES(owner), VALUES(expires_at), expires_at)",
        tripId,
        owner,
        expires);
    return jdbc.query(
        "SELECT fence FROM trip_monitor_lock WHERE trip_id = ? AND owner = ?",
        rs -> rs.next() ? rs.getLong(1) : null,
        tripId,
        owner);
  }

  private void renew(Hold hold) {
    try {
      jdbc.update(
          "UPDATE trip_monitor_lock SET expires_at = ? WHERE trip_id = ? AND owner = ? AND fence = ?",
          LocalDateTime.now().plusNanos(leaseMs * 1_000_000),
          hold.tripId,
          hold.owner,
          hold.fence);
    } catch (DataAccessException ex) {
      log.error("failed to renew trip monitor lock tripId={}", hold.tripId, ex);
    }
  }

  private void release(Long tripId, String owner, long fence) {
    try {
      jdbc.update(
          "DELETE FROM trip_monitor_lock WHERE trip_id = ? AND owner = ? AND fence = ?",
          tripId,
          owner,
          fence);
    } catch (DataAccessException ex) {
      log.error("failed to release trip monitor lock tripId={}", tripId, ex);
    }
  }

  private record Hold(Long tripId, String owner, long fence) {}
}
