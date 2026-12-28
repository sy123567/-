package com.trip.adaptive.monitor;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.trip.adaptive.domain.OutboxMessage;
import com.trip.adaptive.domain.OutboxMessage.Status;
import com.trip.adaptive.monitor.queue.EventIngestMessage;
import com.trip.adaptive.monitor.queue.EventQueueNames;
import com.trip.adaptive.monitor.queue.OutboxRelay;
import com.trip.adaptive.repository.OutboxMessageRepository;

@SpringBootTest
class OutboxRelayTest {
  @Autowired OutboxMessageRepository outbox;
  @Autowired OutboxRelay relay;
  @Autowired com.fasterxml.jackson.databind.ObjectMapper mapper;

  @Test
  void pendingRowIsClaimedAndMarkedSent() throws Exception {
    OutboxMessage row = new OutboxMessage();
    row.setExchangeName(EventQueueNames.EXCHANGE);
    row.setRoutingKey(EventQueueNames.ROUTING_MAIN);
    row.setPayload(mapper.writeValueAsString(EventIngestMessage.scan(1L, false)));
    row.setStatus(Status.PENDING);
    row.setAttemptCount(0);
    row.setNextAttemptAt(LocalDateTime.now().minusSeconds(1));
    row.setCreatedAt(LocalDateTime.now());
    row.setUpdatedAt(LocalDateTime.now());
    OutboxMessage saved = outbox.save(row);

    relay.relay();

    OutboxMessage after = outbox.findById(saved.getId()).orElseThrow();
    assertThat(after.getStatus()).isEqualTo(Status.SENT);
  }

  @Test
  void concurrentClaimOnlySucceedsOnce() {
    OutboxMessage row = new OutboxMessage();
    row.setExchangeName(EventQueueNames.EXCHANGE);
    row.setRoutingKey(EventQueueNames.ROUTING_MAIN);
    row.setPayload("{}");
    row.setStatus(Status.PENDING);
    row.setAttemptCount(0);
    row.setNextAttemptAt(LocalDateTime.now());
    row.setCreatedAt(LocalDateTime.now());
    row.setUpdatedAt(LocalDateTime.now());
    OutboxMessage saved = outbox.save(row);
    int first = outbox.claimPending(saved.getId());
    int second = outbox.claimPending(saved.getId());
    assertThat(first).isEqualTo(1);
    assertThat(second).isEqualTo(0);
  }
}
