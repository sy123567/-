package com.trip.adaptive.support;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.RabbitMQContainer;

/** 优先用 Testcontainers 拉起 RabbitMQ；没有 Docker 时退回本机 5672。两者都没有则跳过测试。 */
public final class BrokerAvailability {
  private static final Object LOCK = new Object();
  private static RabbitMQContainer container;
  private static String description = "none";

  private BrokerAvailability() {}

  public static boolean rabbit() {
    if (docker()) return true;
    return portOpen(5672);
  }

  public static String describe() {
    return description;
  }

  public static void registerRabbit(DynamicPropertyRegistry registry) {
    synchronized (LOCK) {
      if (docker()) {
        if (container == null) {
          container = new RabbitMQContainer("rabbitmq:3.13-management");
          container.start();
        }
        description = "testcontainers:" + container.getHost() + ":" + container.getAmqpPort();
        registry.add("spring.rabbitmq.host", container::getHost);
        registry.add("spring.rabbitmq.port", container::getAmqpPort);
      } else {
        description = "[::1]:5672";
        // Spring AMQP 要求 IPv6 地址加方括号。
        registry.add("spring.rabbitmq.host", () -> "[::1]");
        registry.add("spring.rabbitmq.port", () -> "5672");
      }
    }
    registry.add("spring.rabbitmq.username", () -> "guest");
    registry.add("spring.rabbitmq.password", () -> "guest");
    registry.add("spring.rabbitmq.publisher-confirm-type", () -> "correlated");
    registry.add("spring.rabbitmq.publisher-returns", () -> "true");
    registry.add("app.mq.enabled", () -> "true");
    registry.add("app.mq.retry-ttl-ms", () -> "300");
    registry.add("app.mq.max-attempts", () -> "3");
    registry.add("spring.rabbitmq.listener.simple.missing-queues-fatal", () -> "false");
  }

  private static boolean docker() {
    try {
      return DockerClientFactory.instance().isDockerAvailable();
    } catch (Throwable ex) {
      return false;
    }
  }

  private static boolean portOpen(int port) {
    try (Socket socket = new Socket()) {
      // 同 EmbeddedRedis：本机沙箱里 Java 走 IPv4 回环会丢包/挂起，走 ::1 正常。
      socket.connect(new InetSocketAddress("::1", port), 300);
      return true;
    } catch (IOException ex) {
      return false;
    }
  }
}
