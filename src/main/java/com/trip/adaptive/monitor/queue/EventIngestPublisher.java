package com.trip.adaptive.monitor.queue;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trip.adaptive.domain.ExternalEvent;
import com.trip.adaptive.domain.OutboxMessage;
import com.trip.adaptive.domain.OutboxMessage.Status;
import com.trip.adaptive.repository.OutboxMessageRepository;

@Component
public class EventIngestPublisher {
  private static final Logger log = LoggerFactory.getLogger(EventIngestPublisher.class);

  private final RabbitTemplate rabbitTemplate;
  private final OutboxMessageRepository outbox;
  private final ObjectMapper objectMapper;

  public EventIngestPublisher(
      RabbitTemplate rabbitTemplate, OutboxMessageRepository outbox, ObjectMapper objectMapper) {
    this.rabbitTemplate = rabbitTemplate;
    this.outbox = outbox;
    this.objectMapper = objectMapper;
  }

  public void publishExternal(ExternalEvent event) {
    send(EventQueueNames.ROUTING_MAIN, EventIngestMessage.external(event));
  }

  public void publishScan(Long tripId, boolean force) {
    send(EventQueueNames.ROUTING_MAIN, EventIngestMessage.scan(tripId, force));
  }

  public void send(String routingKey, EventIngestMessage payload) {
    OutboxMessage row = new OutboxMessage();
    row.setExchangeName(EventQueueNames.EXCHANGE);
    row.setRoutingKey(routingKey);
    row.setPayload(toJson(payload));
    row.setStatus(Status.PENDING);
    row.setAttemptCount(0);
    row.setNextAttemptAt(LocalDateTime.now());
    row.setCreatedAt(LocalDateTime.now());
    row.setUpdatedAt(LocalDateTime.now());
    OutboxMessage saved = outbox.save(row);
    try {
      sendRaw(routingKey, payload);
      saved.setStatus(Status.SENT);
      saved.setUpdatedAt(LocalDateTime.now());
      outbox.save(saved);
    } catch (RuntimeException ex) {
      log.warn(
          "outbox {} first publish failed, relay will retry: {}", saved.getId(), ex.getMessage());
      throw ex;
    }
  }

  public void sendRaw(String routingKey, EventIngestMessage payload) {
    CorrelationData correlation = new CorrelationData();
    rabbitTemplate.convertAndSend(EventQueueNames.EXCHANGE, routingKey, payload, correlation);
    try {
      CorrelationData.Confirm confirm = correlation.getFuture().get(5, TimeUnit.SECONDS);
      if (confirm == null || !confirm.isAck()) {
        String reason = confirm == null ? "no confirm" : confirm.getReason();
        throw new IllegalStateException("RabbitMQ 拒绝了事件消息: " + reason);
      }
    } catch (TimeoutException | ExecutionException ex) {
      throw new IllegalStateException("等待 RabbitMQ 发布确认失败", ex);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("等待 RabbitMQ 发布确认被中断", ex);
    }
  }

  private String toJson(EventIngestMessage payload) {
    try {
      return objectMapper.writeValueAsString(payload);
    } catch (JsonProcessingException ex) {
      throw new IllegalStateException("事件消息序列化失败", ex);
    }
  }
}
