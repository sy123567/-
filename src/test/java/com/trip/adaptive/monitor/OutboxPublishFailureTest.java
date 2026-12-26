package com.trip.adaptive.monitor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;

import com.trip.adaptive.domain.OutboxMessage.Status;
import com.trip.adaptive.monitor.queue.EventIngestPublisher;
import com.trip.adaptive.repository.OutboxMessageRepository;

@SpringBootTest
class OutboxPublishFailureTest {
  @MockBean RabbitTemplate rabbitTemplate;
  @Autowired EventIngestPublisher publisher;
  @Autowired OutboxMessageRepository outbox;

  @Test
  void publishFailureLeavesPendingOutboxRow() {
    doThrow(new IllegalStateException("broker down"))
        .when(rabbitTemplate)
        .convertAndSend(anyString(), anyString(), any(Object.class), any(CorrelationData.class));
    publisher.publishScan(42L, false);
    assertThat(outbox.findAll().stream().anyMatch(row -> row.getStatus() == Status.PENDING))
        .isTrue();
  }
}
