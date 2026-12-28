package com.trip.adaptive.service;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * WebSocket 跨实例事件总线。
 *
 * <p>开启 Redis 时只把事件发布到 Redis Pub/Sub，由每个实例的订阅者向本机 STOMP 客户端广播。Redis
 * 只负责瞬时扇出，数据库和 Outbox 仍然是通知的持久化来源。Redis 不可用时降级为本机直发，避免缓存故障阻断主业务。
 */
@Service
public class WebSocketEventBus {
  private static final Logger log = LoggerFactory.getLogger(WebSocketEventBus.class);

  private final StringRedisTemplate redis;
  private final SimpMessagingTemplate messaging;
  private final ObjectMapper objectMapper;
  private final boolean redisEnabled;
  private final String channel;

  public WebSocketEventBus(
      StringRedisTemplate redis,
      SimpMessagingTemplate messaging,
      ObjectMapper objectMapper,
      @Value("${app.websocket.redis-enabled:true}") boolean redisEnabled,
      @Value("${app.websocket.redis-channel:trip:ws:events}") String channel) {
    this.redis = redis;
    this.messaging = messaging;
    this.objectMapper = objectMapper;
    this.redisEnabled = redisEnabled;
    this.channel = channel;
  }

  /** 在当前事务提交后广播，事务外则立即广播。 */
  public void publishAfterCommit(String destination, Object payload) {
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      publish(destination, payload);
      return;
    }
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            publish(destination, payload);
          }
        });
  }

  public void publish(String destination, Object payload) {
    if (!redisEnabled) {
      messaging.convertAndSend(destination, payload);
      return;
    }
    try {
      redis.convertAndSend(channel, encode(destination, payload));
    } catch (RuntimeException ex) {
      log.warn("Redis WebSocket fan-out failed, using local delivery: {}", ex.toString());
      messaging.convertAndSend(destination, payload);
    }
  }

  /** Redis 订阅回调只负责把本实例收到的事件交给 STOMP。 */
  public void onRedisMessage(byte[] body) {
    try {
      JsonNode event = objectMapper.readTree(new String(body, StandardCharsets.UTF_8));
      String destination = event.path("destination").asText(null);
      JsonNode payload = event.get("payload");
      if (destination == null || payload == null) {
        log.warn("Ignore malformed WebSocket event from Redis");
        return;
      }
      messaging.convertAndSend(destination, payload);
    } catch (Exception ex) {
      log.error("Failed to consume Redis WebSocket event", ex);
    }
  }

  private String encode(String destination, Object payload) {
    try {
      return objectMapper.writeValueAsString(Map.of("destination", destination, "payload", payload));
    } catch (JsonProcessingException ex) {
      throw new IllegalArgumentException("WebSocket payload cannot be serialized", ex);
    }
  }
}
