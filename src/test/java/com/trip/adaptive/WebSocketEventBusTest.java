package com.trip.adaptive;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trip.adaptive.service.WebSocketEventBus;

class WebSocketEventBusTest {
  private final ObjectMapper objectMapper = new ObjectMapper();

  @Test
  void disabledModeDeliversLocally() {
    StringRedisTemplate redis = org.mockito.Mockito.mock(StringRedisTemplate.class);
    SimpMessagingTemplate messaging = org.mockito.Mockito.mock(SimpMessagingTemplate.class);
    WebSocketEventBus bus = new WebSocketEventBus(redis, messaging, objectMapper, false, "test");

    bus.publish("/topic/trips/1", java.util.Map.of("type", "changed"));

    verify(messaging).convertAndSend(eq("/topic/trips/1"), any(Object.class));
  }

  @Test
  void redisModePublishesEnvelopeAndSubscriberFansOut() {
    StringRedisTemplate redis = org.mockito.Mockito.mock(StringRedisTemplate.class);
    SimpMessagingTemplate messaging = org.mockito.Mockito.mock(SimpMessagingTemplate.class);
    when(redis.convertAndSend(anyString(), anyString())).thenReturn(1L);
    WebSocketEventBus bus = new WebSocketEventBus(redis, messaging, objectMapper, true, "trip:test");

    bus.publish("/topic/trips/2", java.util.Map.of("type", "replanned"));

    verify(redis).convertAndSend(eq("trip:test"), anyString());
    bus.onRedisMessage(
        "{\"destination\":\"/topic/trips/2\",\"payload\":{\"type\":\"replanned\"}}"
            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    verify(messaging).convertAndSend(eq("/topic/trips/2"), any(JsonNode.class));
  }
}
