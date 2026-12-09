package com.trip.adaptive.repository;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.trip.adaptive.domain.OutboxMessage;
import com.trip.adaptive.domain.OutboxMessage.Status;

public interface OutboxMessageRepository extends JpaRepository<OutboxMessage, Long> {
  List<OutboxMessage> findTop100ByStatusAndNextAttemptAtBeforeOrderByCreatedAtAsc(
      Status status, LocalDateTime now);

  List<OutboxMessage> findTop100ByStatusAndUpdatedAtBeforeOrderByUpdatedAtAsc(
      Status status, LocalDateTime cutoff);

  /** 状态机 CAS 认领：只有仍是 PENDING 的行才能被认领成 SENDING。多实例同时跑 relay 时， 同一行只有一个实例能认领成功，避免重复补投。 */
  @Modifying
  @Transactional
  @Query(
      "UPDATE OutboxMessage o SET o.status = 'SENDING', o.updatedAt = CURRENT_TIMESTAMP"
          + " WHERE o.id = :id AND o.status = 'PENDING'")
  int claimPending(@Param("id") Long id);

  @Modifying
  @Transactional
  @Query(
      "UPDATE OutboxMessage o SET o.status = 'SENT', o.updatedAt = CURRENT_TIMESTAMP"
          + " WHERE o.id = :id")
  int markSent(@Param("id") Long id);

  @Modifying
  @Transactional
  @Query(
      "UPDATE OutboxMessage o SET o.status = 'PENDING', o.attemptCount = :attempts,"
          + " o.nextAttemptAt = :nextAttemptAt, o.lastError = :lastError,"
          + " o.updatedAt = CURRENT_TIMESTAMP WHERE o.id = :id AND o.status = 'SENDING'")
  int markRetry(
      @Param("id") Long id,
      @Param("attempts") int attempts,
      @Param("nextAttemptAt") LocalDateTime nextAttemptAt,
      @Param("lastError") String lastError);

  @Modifying
  @Transactional
  @Query(
      "UPDATE OutboxMessage o SET o.status = 'FAILED', o.attemptCount = :attempts,"
          + " o.lastError = :lastError, o.updatedAt = CURRENT_TIMESTAMP"
          + " WHERE o.id = :id AND o.status = 'SENDING'")
  int markFailed(
      @Param("id") Long id, @Param("attempts") int attempts, @Param("lastError") String lastError);

  /** 认领后崩溃会留下超时的 SENDING 行，重置回 PENDING 等下一轮补投。 */
  @Modifying
  @Transactional
  @Query(
      "UPDATE OutboxMessage o SET o.status = 'PENDING', o.updatedAt = CURRENT_TIMESTAMP"
          + " WHERE o.id = :id AND o.status = 'SENDING'")
  int resetStale(@Param("id") Long id);
}
