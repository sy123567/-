package com.trip.adaptive.monitor.queue;

import java.time.LocalDateTime;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.trip.adaptive.domain.OutboxMessage;
import com.trip.adaptive.domain.OutboxMessage.Status;
import com.trip.adaptive.repository.OutboxMessageRepository;

@Service
public class OutboxStore {
  private final OutboxMessageRepository outbox;

  public OutboxStore(OutboxMessageRepository outbox) {
    this.outbox = outbox;
  }

  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public OutboxMessage insertPending(String routingKey, String payload) {
    OutboxMessage row = new OutboxMessage();
    row.setExchangeName(EventQueueNames.EXCHANGE);
    row.setRoutingKey(routingKey);
    row.setPayload(payload);
    row.setStatus(Status.PENDING);
    row.setAttemptCount(0);
    row.setNextAttemptAt(LocalDateTime.now());
    row.setCreatedAt(LocalDateTime.now());
    row.setUpdatedAt(LocalDateTime.now());
    return outbox.saveAndFlush(row);
  }

  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void markSent(Long id) {
    outbox
        .findById(id)
        .ifPresent(
            row -> {
              row.setStatus(Status.SENT);
              row.setUpdatedAt(LocalDateTime.now());
              outbox.save(row);
            });
  }
}
