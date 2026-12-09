package com.trip.adaptive.monitor.queue;

import java.io.IOException;

import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import com.rabbitmq.client.Channel;
import com.trip.adaptive.monitor.service.EventIngestionService;
import com.trip.adaptive.monitor.service.TripMonitorGuard;

/** 手动 ack。处理成功才确认；失败时把加了次数的消息丢进延迟重试队列，超过次数进入死信队列，然后确认原消息，避免无限重回原队列。 */
@Component
@ConditionalOnProperty(name = "app.mq.enabled", havingValue = "true")
public class EventIngestListener {
  private final EventIngestionService ingestion;
  private final TripMonitorGuard guard;
  private final EventIngestPublisher publisher;
  private final int maxAttempts;

  public EventIngestListener(
      EventIngestionService ingestion,
      TripMonitorGuard guard,
      EventIngestPublisher publisher,
      @Value("${app.mq.max-attempts:3}") int maxAttempts) {
    this.ingestion = ingestion;
    this.guard = guard;
    this.publisher = publisher;
    this.maxAttempts = Math.max(1, maxAttempts);
  }

  @RabbitListener(queues = EventQueueNames.QUEUE, ackMode = "MANUAL")
  public void onMessage(
      EventIngestMessage message,
      Channel channel,
      @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag)
      throws IOException {
    try {
      handle(message);
      channel.basicAck(deliveryTag, false);
    } catch (RuntimeException ex) {
      try {
        int next = message.attempt() + 1;
        if (next >= maxAttempts) {
          // 原消息本身还在队列里，转发重试/死信不用再写 outbox 行。
          publisher.sendRaw(EventQueueNames.ROUTING_DEAD, message.withAttempt(next));
        } else {
          publisher.sendRaw(EventQueueNames.ROUTING_RETRY, message.withAttempt(next));
        }
        channel.basicAck(deliveryTag, false);
      } catch (RuntimeException publishFailed) {
        channel.basicNack(deliveryTag, false, true);
      }
    }
  }

  private void handle(EventIngestMessage message) {
    if (EventIngestMessage.SCAN.equals(message.kind())) {
      Long tripId = message.tripId();
      boolean force = Boolean.TRUE.equals(message.force());
      // 锁在事务外面拿：消费者线程先抢分布式锁，再进 ingestAllForTrip 的事务。
      guard.runExclusively(tripId, () -> ingestion.ingestAllForTrip(tripId, force));
      return;
    }
    if (message.event() == null) throw new IllegalArgumentException("缺少事件正文");
    var event = message.event();
    if (event.getSource() == null
        || event.getPlaceName() == null
        || event.getStartTime() == null
        || event.getTripId() == null) {
      throw new IllegalArgumentException("事件缺少幂等键 source/placeName/startTime/tripId");
    }
    if ("__poison__".equals(event.getTitle())) {
      throw new IllegalStateException("poison message");
    }
    ingestion.saveIfAbsent(event);
  }
}
