package com.trip.adaptive.monitor.queue;

public final class EventQueueNames {
  public static final String EXCHANGE = "trip.events";
  public static final String ROUTING_MAIN = "event.ingest";
  public static final String ROUTING_RETRY = "event.ingest.retry";
  public static final String ROUTING_DEAD = "event.ingest.dead";
  public static final String QUEUE = "trip.events.ingest";
  public static final String RETRY_QUEUE = "trip.events.ingest.retry";
  public static final String DEAD_QUEUE = "trip.events.ingest.dlq";

  private EventQueueNames() {}
}
