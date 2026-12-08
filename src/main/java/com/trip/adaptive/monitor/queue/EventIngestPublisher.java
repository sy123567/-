package com.trip.adaptive.monitor.queue;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.trip.adaptive.domain.ExternalEvent;

/** 发布事件接入消息，并等待 broker 的 publisher confirm。未确认则抛错，调用方不会误以为已经入队。 */
@Component
@ConditionalOnProperty(name = "app.mq.enabled", havingValue = "true")
public class EventIngestPublisher {
  private final RabbitTemplate rabbitTemplate;

  public EventIngestPublisher(RabbitTemplate rabbitTemplate) {
    this.rabbitTemplate = rabbitTemplate;
  }

  public void publishExternal(ExternalEvent event) {
    send(EventQueueNames.ROUTING_MAIN, EventIngestMessage.external(event));
  }

  public void publishScan(Long tripId, boolean force) {
    send(EventQueueNames.ROUTING_MAIN, EventIngestMessage.scan(tripId, force));
  }

  public void send(String routingKey, EventIngestMessage payload) {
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
}
