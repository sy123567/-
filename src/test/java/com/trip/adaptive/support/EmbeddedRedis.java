package com.trip.adaptive.support;

import java.net.ServerSocket;

import redis.embedded.RedisServer;

/**
 * 测试用的内嵌 Redis。端口 0 让操作系统分配，避免和本机 6379 冲突。
 *
 * <p>绑定 IPv6 回环 ::1 而不是 127.0.0.1：本机沙箱里 Java 走 IPv4 回环连服务会丢包/挂起（Lettuce 连不上内嵌 Redis、JDBC 连不上
 * MySQL），走 ::1 则正常。CI 环境一般都有 ::1。
 */
public final class EmbeddedRedis implements AutoCloseable {
  public static final String HOST = "::1";

  private final RedisServer server;
  private final int port;

  private EmbeddedRedis(RedisServer server, int port) {
    this.server = server;
    this.port = port;
  }

  public static EmbeddedRedis start() {
    int port = freePort();
    try {
      RedisServer server = RedisServer.newRedisServer().bind(HOST).port(port).build();
      server.start();
      return new EmbeddedRedis(server, port);
    } catch (RuntimeException ex) {
      throw ex;
    } catch (Exception ex) {
      throw new IllegalStateException(ex);
    }
  }

  private static int freePort() {
    try (ServerSocket socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    } catch (Exception ex) {
      throw new IllegalStateException(ex);
    }
  }

  public int port() {
    return port;
  }

  public String host() {
    return HOST;
  }

  public String address() {
    // Redisson 用 java.net.URL 解析地址，URL.getHost() 会把 [::1] 的方括号也算进 host，
    // 再拼回去就成了 [[::1]。所以这里不加方括号，让 Redisson 自己处理。
    return "redis://" + HOST + ":" + port;
  }

  @Override
  public void close() {
    try {
      server.stop();
    } catch (Exception ignored) {
      // 测试结束时进程已经退出即可。
    }
  }
}
