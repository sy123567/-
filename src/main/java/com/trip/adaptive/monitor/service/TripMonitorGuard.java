package com.trip.adaptive.monitor.service;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.trip.adaptive.exception.ApiException;

/**
 * 同一行程的监测流水线跨实例互斥。锁落在数据库租约表上，获取失败或超时直接拒绝请求，不会退回单机锁。
 *
 * <p>锁必须在业务事务开启之前获取，否则后到的事务可能已经拿到旧快照。
 */
@Component
public class TripMonitorGuard {
  private static final Logger log = LoggerFactory.getLogger(TripMonitorGuard.class);

  private final JdbcTemplate jdbc;
  private final long acquireTimeoutMs;
  private final long leaseMs;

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
    acquire(tripId, owner);
    try {
      return action.get();
    } finally {
      release(tripId, owner);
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

  private void acquire(Long tripId, String owner) {
    long deadline = System.currentTimeMillis() + acquireTimeoutMs;
    while (true) {
      try {
        if (tryAcquire(tripId, owner)) return;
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

  boolean tryAcquire(Long tripId, String owner) {
    LocalDateTime expires = LocalDateTime.now().plusNanos(leaseMs * 1_000_000);
    jdbc.update(
        "INSERT INTO trip_monitor_lock (trip_id, owner, expires_at) VALUES (?, ?, ?) "
            + "ON DUPLICATE KEY UPDATE "
            + "owner = IF(expires_at < NOW(6) OR owner = VALUES(owner), VALUES(owner), owner), "
            + "expires_at = IF(expires_at < NOW(6) OR owner = VALUES(owner), VALUES(expires_at), expires_at)",
        tripId,
        owner,
        expires);
    String current =
        jdbc.query(
            "SELECT owner FROM trip_monitor_lock WHERE trip_id = ?",
            rs -> rs.next() ? rs.getString(1) : null,
            tripId);
    return owner.equals(current);
  }

  private void release(Long tripId, String owner) {
    try {
      jdbc.update("DELETE FROM trip_monitor_lock WHERE trip_id = ? AND owner = ?", tripId, owner);
    } catch (DataAccessException ex) {
      log.error("failed to release trip monitor lock tripId={}", tripId, ex);
    }
  }
}
