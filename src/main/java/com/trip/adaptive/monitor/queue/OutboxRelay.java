package com.trip.adaptive.monitor.queue;

import java.time.LocalDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trip.adaptive.domain.OutboxMessage;
import com.trip.adaptive.domain.OutboxMessage.Status;
import com.trip.adaptive.repository.OutboxMessageRepository;

/**
 * outbox 补投：定时把 PENDING 的行重新发往 RabbitMQ。发送端只保证“先落库再发”， 真正的可靠性由这里兜底——写行后、发送前崩溃，或发送被
 * nack/超时，都会在下一轮被捞起重发。
 *
 * <p>重发是 at-least-once：EXTERNAL 靠消费者 {@code saveIfAbsent} 按幂等键去重， SCAN 靠分布式锁 + 幂等落库，所以重复投递是安全的。
 */
@Component
@ConditionalOnProperty(name = "app.mq.enabled", havingValue = "true")
public class OutboxRelay {
  private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
  private static final int BATCH_SIZE = 100;
  private static final long STALE_SENDING_MINUTES = 5;

  private final OutboxMessageRepository outbox;
  private final EventIngestPublisher publisher;
  private final ObjectMapper objectMapper;
  private final int maxAttempts;
  private final long backoffBaseMs;
  private final long maxBackoffMs;

  public OutboxRelay(
      OutboxMessageRepository outbox,
      EventIngestPublisher publisher,
      ObjectMapper objectMapper,
      @Value("${app.mq.outbox-max-attempts:10}") int maxAttempts,
      @Value("${app.mq.outbox-backoff-base-ms:5000}") long backoffBaseMs,
      @Value("${app.mq.outbox-backoff-max-ms:300000}") long maxBackoffMs) {
    this.outbox = outbox;
    this.publisher = publisher;
    this.objectMapper = objectMapper;
    this.maxAttempts = Math.max(1, maxAttempts);
    this.backoffBaseMs = Math.max(100, backoffBaseMs);
    this.maxBackoffMs = Math.max(backoffBaseMs, maxBackoffMs);
  }

  @Scheduled(fixedDelayString = "${app.mq.outbox-relay-delay-ms:10000}")
  public void relay() {
    LocalDateTime now = LocalDateTime.now();
    resetStale(now);
    List<OutboxMessage> due =
        outbox.findTop100ByStatusAndNextAttemptAtBeforeOrderByCreatedAtAsc(Status.PENDING, now);
    int sent = 0;
    int failed = 0;
    for (OutboxMessage row : due) {
      if (outbox.claimPending(row.getId()) != 1) continue;
      try {
        EventIngestMessage message =
            objectMapper.readValue(row.getPayload(), EventIngestMessage.class);
        publisher.sendRaw(row.getRoutingKey(), message);
        outbox.markSent(row.getId());
        sent++;
      } catch (Exception ex) {
        failed++;
        handleFailure(row, ex, now);
      }
    }
    if (sent > 0 || failed > 0) {
      log.info("outbox 补投：发送 {} 条，失败 {} 条", sent, failed);
    }
  }

  private void resetStale(LocalDateTime now) {
    List<OutboxMessage> stale =
        outbox.findTop100ByStatusAndUpdatedAtBeforeOrderByUpdatedAtAsc(
            Status.SENDING, now.minusMinutes(STALE_SENDING_MINUTES));
    for (OutboxMessage row : stale) {
      outbox.resetStale(row.getId());
    }
    if (!stale.isEmpty()) {
      log.warn("outbox 重置超时 SENDING 行 {} 条", stale.size());
    }
  }

  private void handleFailure(OutboxMessage row, Exception ex, LocalDateTime now) {
    int attempts = row.getAttemptCount() + 1;
    String error = truncate(ex.getMessage() == null ? ex.toString() : ex.getMessage());
    if (attempts >= maxAttempts) {
      outbox.markFailed(row.getId(), attempts, error);
      log.warn("outbox 行 {} 达到最大尝试次数 {}，标 FAILED：{}", row.getId(), maxAttempts, error);
      return;
    }
    long delay = Math.min(maxBackoffMs, backoffBaseMs * (1L << Math.min(attempts - 1, 10)));
    outbox.markRetry(row.getId(), attempts, now.plusNanos(delay * 1_000_000), error);
    log.warn("outbox 行 {} 第 {} 次补投失败，{}ms 后重试：{}", row.getId(), attempts, delay, error);
  }

  private static String truncate(String text) {
    if (text == null) return null;
    return text.length() <= 1000 ? text : text.substring(0, 1000);
  }
}
