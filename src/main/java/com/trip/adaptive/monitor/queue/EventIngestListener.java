package com.trip.adaptive.monitor.queue;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import com.rabbitmq.client.Channel;
import com.trip.adaptive.monitor.service.EventIngestionService;
import com.trip.adaptive.monitor.service.TripMonitorGuard;

@Component
public class EventIngestListener {
  private static final Logger log = LoggerFactory.getLogger(EventIngestListener.class);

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
      log.warn("event ingest failed attempt={}: {}", message.attempt(), ex.getMessage());
      try {
        int next = message.attempt() + 1;
        if (next >= maxAttempts) {
          publisher.sendRaw(EventQueueNames.ROUTING_DEAD, message.withAttempt(next));
        } else {
          publisher.sendRaw(EventQueueNames.ROUTING_RETRY, message.withAttempt(next));
        }
        channel.basicAck(deliveryTag, false);
      } catch (RuntimeException publishFailed) {
        log.error("failed to republish ingest message", publishFailed);
        channel.basicNack(deliveryTag, false, true);
      }
    }
  }

  @RabbitListener(queues = EventQueueNames.DEAD_QUEUE, ackMode = "MANUAL")
  public void onDead(
      EventIngestMessage message,
      Channel channel,
      @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag)
      throws IOException {
    log.error(
        "event ingest moved to dead letter kind={} tripId={} attempt={}",
        message.kind(),
        message.tripId(),
        message.attempt());
    channel.basicAck(deliveryTag, false);
  }

  private void handle(EventIngestMessage message) {
    if (EventIngestMessage.SCAN.equals(message.kind())) {
      Long tripId = message.tripId();
      boolean force = Boolean.TRUE.equals(message.force());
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
    ingestion.saveIfAbsent(event);
  }
}
