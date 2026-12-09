package com.trip.adaptive.ai;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import com.trip.adaptive.domain.User;

import io.micrometer.core.instrument.MeterRegistry;

/** 只限制首页智能体 {@code POST /api/ai/assistant}。Redis 故障时放行，避免限流组件把助手打挂。 */
@Component
public class AiAssistantRateLimitInterceptor implements HandlerInterceptor {
  private static final Logger log = LoggerFactory.getLogger(AiAssistantRateLimitInterceptor.class);

  private final AiTokenBucket bucket;
  private final boolean enabled;
  private final MeterRegistry meterRegistry;

  public AiAssistantRateLimitInterceptor(
      AiTokenBucket bucket,
      @Value("${app.ai.rate-limit.enabled:true}") boolean enabled,
      MeterRegistry meterRegistry) {
    this.bucket = bucket;
    this.enabled = enabled;
    this.meterRegistry = meterRegistry;
  }

  @Override
  public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
      throws Exception {
    if (!enabled || !"POST".equalsIgnoreCase(request.getMethod())) return true;
    boolean allowed;
    try {
      allowed = bucket.tryAcquire(owner(request));
    } catch (DataAccessException ex) {
      // Redis 不可用时放行是刻意的设计（别把助手打挂），但必须计数并记日志，
      // 否则压测里会出现无法解释的多放行。
      meterRegistry.counter("ai.bucket.tryAcquire", "result", "failopen.exception").increment();
      log.warn("令牌桶 Redis 访问失败，放行 uri={}", request.getRequestURI(), ex);
      return true;
    }
    if (allowed) return true;
    response.setStatus(429);
    response.setContentType("application/json;charset=UTF-8");
    response.getWriter().write("{\"message\":\"请求过于频繁，请稍后再试\"}");
    return false;
  }

  private static String owner(HttpServletRequest request) {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication != null
        && authentication.getPrincipal() instanceof User user
        && user.getId() != null) {
      return "u:" + user.getId();
    }
    return "ip:" + request.getRemoteAddr();
  }
}
