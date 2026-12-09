package com.trip.adaptive.monitor.queue;

import com.trip.adaptive.domain.ExternalEvent;

/** 事件接入队列的消息体。EXTERNAL 走幂等落库，SCAN 走整段监测流水线。 */
public record EventIngestMessage(
    String kind, ExternalEvent event, Long tripId, Boolean force, int attempt) {
  public static final String EXTERNAL = "EXTERNAL";
  public static final String SCAN = "SCAN";

  public static EventIngestMessage external(ExternalEvent event) {
    return new EventIngestMessage(EXTERNAL, event, event.getTripId(), null, 0);
  }

  public static EventIngestMessage scan(Long tripId, boolean force) {
    return new EventIngestMessage(SCAN, null, tripId, force, 0);
  }

  public EventIngestMessage withAttempt(int next) {
    return new EventIngestMessage(kind, event, tripId, force, next);
  }
}
