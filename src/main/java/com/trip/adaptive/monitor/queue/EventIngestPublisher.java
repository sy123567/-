package com.trip.adaptive.monitor.queue;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trip.adaptive.domain.ExternalEvent;
import com.trip.adaptive.domain.OutboxMessage;
import com.trip.adaptive.domain.OutboxMessage.Status;
import com.trip.adaptive.repository.OutboxMessageRepository;

/**
 * 发布事件接入消息，并等待 broker 的 publisher confirm。未确认则抛错，调用方不会误以为已经入队。
 *
 * <p>可靠性：先写 outbox 行（PENDING，立即提交）再发送，确认到达后标 SENT。写行后、发送前崩溃， 或发送被 nack/超时，行会留在 PENDING，由 {@code
 * OutboxRelay} 定时补投。发送失败时仍抛错 （保持原有行为：调用方知道这次没发出去），但消息已落库，不会丢。
 */
@Component
@ConditionalOnProperty(name = "app.mq.enabled", havingValue = "true")
public class EventIngestPublisher {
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

  /** 新消息的首次发送：先落库再发。落库用仓库自带的事务立即提交，不依赖调用方的事务， 这样写行后崩溃也能被 relay 捞起。 */
  public void send(String routingKey, EventIngestMessage payload) {
    String json = toJson(payload);
    OutboxMessage row = new OutboxMessage();
    row.setExchange(EventQueueNames.EXCHANGE);
    row.setRoutingKey(routingKey);
    row.setPayload(json);
    row.setStatus(Status.PENDING);
    row.setAttemptCount(0);
    row.setNextAttemptAt(LocalDateTime.now());
    row.setCreatedAt(LocalDateTime.now());
    row.setUpdatedAt(LocalDateTime.now());
    OutboxMessage saved = outbox.save(row);
    sendRaw(routingKey, payload);
    outbox.markSent(saved.getId());
  }

  /**
   * 不写 outbox 的裸发送，供两处用：① relay 补投（行已经在库里了）；② listener 的重试/死信转发 （原消息本身还在队列里，丢了会由 requeue
   * 兜底，不需要再写一行）。
   */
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
