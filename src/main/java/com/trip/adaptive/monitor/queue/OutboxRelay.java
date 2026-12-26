package com.trip.adaptive.monitor.queue;

import java.time.LocalDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trip.adaptive.domain.OutboxMessage;
import com.trip.adaptive.domain.OutboxMessage.Status;
import com.trip.adaptive.repository.OutboxMessageRepository;

@Component
public class OutboxRelay {
  private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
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
      log.info("outbox relay sent={} failed={}", sent, failed);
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
      log.warn("reset stale outbox sending rows={}", stale.size());
    }
  }

  private void handleFailure(OutboxMessage row, Exception ex, LocalDateTime now) {
    int attempts = row.getAttemptCount() + 1;
    String error = truncate(ex.getMessage() == null ? ex.toString() : ex.getMessage());
    if (attempts >= maxAttempts) {
      outbox.markFailed(row.getId(), attempts, error);
      log.warn("outbox {} reached max attempts {}: {}", row.getId(), maxAttempts, error);
      return;
    }
    long delay = Math.min(maxBackoffMs, backoffBaseMs * (1L << Math.min(attempts - 1, 10)));
    outbox.markRetry(row.getId(), attempts, now.plusNanos(delay * 1_000_000), error);
    log.warn("outbox {} attempt {} failed, retry in {}ms: {}", row.getId(), attempts, delay, error);
  }

  private static String truncate(String text) {
    if (text == null) return null;
    return text.length() <= 1000 ? text : text.substring(0, 1000);
  }
}
