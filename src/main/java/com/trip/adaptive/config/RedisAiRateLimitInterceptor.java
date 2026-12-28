package com.trip.adaptive.config;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/** 对高成本 AI 接口做跨实例限流，计数和窗口初始化在同一段 Lua 中完成。 */
@Component
public class RedisAiRateLimitInterceptor implements HandlerInterceptor {
  private static final Logger log = LoggerFactory.getLogger(RedisAiRateLimitInterceptor.class);
  private static final String KEY_PREFIX = "trip:rate:ai:";
  private static final DefaultRedisScript<Long> INCREMENT_SCRIPT =
      new DefaultRedisScript<>(
          "local current = redis.call('INCR', KEYS[1]) "
              + "if current == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end "
              + "return current",
          Long.class);

  private final StringRedisTemplate redis;
  private final boolean enabled;
  private final long windowMs;
  private final long maxRequests;
  private final boolean failOpen;

  public RedisAiRateLimitInterceptor(
      StringRedisTemplate redis,
      @Value("${app.rate-limit.ai.enabled:true}") boolean enabled,
      @Value("${app.rate-limit.ai.window-ms:60000}") long windowMs,
      @Value("${app.rate-limit.ai.requests:30}") long maxRequests,
      @Value("${app.rate-limit.ai.redis-fail-open:false}") boolean failOpen) {
    this.redis = redis;
    this.enabled = enabled;
    this.windowMs = Math.max(1000, windowMs);
    this.maxRequests = Math.max(1, maxRequests);
    this.failOpen = failOpen;
  }

  @Override
  public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
      throws Exception {
    if (!enabled) return true;
    String key = KEY_PREFIX + digest(identity(request));
    try {
      Long current = redis.execute(INCREMENT_SCRIPT, List.of(key), String.valueOf(windowMs));
      if (current == null || current <= maxRequests) return true;
      response.setStatus(429);
      response.setContentType("application/json;charset=UTF-8");
      response.setHeader("Retry-After", String.valueOf(Math.max(1, windowMs / 1000)));
      response.getWriter().write("{\"ok\":false,\"error\":\"AI 请求过于频繁，请稍后重试\"}");
      return false;
    } catch (RuntimeException ex) {
      if (failOpen) {
        log.warn("Redis AI rate limiter unavailable, allowing request: {}", ex.toString());
        return true;
      }
      log.error("Redis AI rate limiter unavailable", ex);
      response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
      response.setContentType("application/json;charset=UTF-8");
      response.getWriter().write("{\"ok\":false,\"error\":\"AI 服务暂不可用\"}");
      return false;
    }
  }

  private static String identity(HttpServletRequest request) {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication != null
        && authentication.isAuthenticated()
        && !(authentication instanceof AnonymousAuthenticationToken)) {
      return "user:" + authentication.getName();
    }
    return "ip:" + request.getRemoteAddr();
  }

  private static String digest(String value) {
    try {
      return HexFormat.of()
          .formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)))
          .substring(0, 24);
    } catch (Exception ex) {
      throw new IllegalStateException("无法计算限流键", ex);
    }
  }
}
