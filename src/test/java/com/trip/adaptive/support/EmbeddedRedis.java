package com.trip.adaptive.support;

import java.net.ServerSocket;

import redis.embedded.RedisServer;

/** 测试用的内嵌 Redis。端口 0 让操作系统分配，避免和本机 6379 冲突。 */
public final class EmbeddedRedis implements AutoCloseable {
  private final RedisServer server;
  private final int port;

  private EmbeddedRedis(RedisServer server, int port) {
    this.server = server;
    this.port = port;
  }

  public static EmbeddedRedis start() {
    int port = freePort();
    try {
      RedisServer server = RedisServer.newRedisServer().bind("127.0.0.1").port(port).build();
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

  public String address() {
    return "redis://127.0.0.1:" + port;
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
