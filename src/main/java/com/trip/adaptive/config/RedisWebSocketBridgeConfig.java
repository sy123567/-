package com.trip.adaptive.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import com.trip.adaptive.service.WebSocketEventBus;

/** Redis Pub/Sub 订阅器。关闭开关时测试和单机开发不会建立长连接。 */
@Configuration
@ConditionalOnProperty(
    prefix = "app.websocket", name = "redis-enabled", havingValue = "true", matchIfMissing = true)
public class RedisWebSocketBridgeConfig {
  @Bean
  RedisMessageListenerContainer redisWebSocketListenerContainer(
      RedisConnectionFactory connectionFactory,
      WebSocketEventBus eventBus,
      @Value("${app.websocket.redis-channel:trip:ws:events}") String channel) {
    RedisMessageListenerContainer container = new RedisMessageListenerContainer();
    container.setConnectionFactory(connectionFactory);
    container.addMessageListener(
        (message, pattern) -> eventBus.onRedisMessage(message.getBody()), new ChannelTopic(channel));
    return container;
  }
}
