package com.trip.adaptive.ai;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import com.trip.adaptive.domain.User;

/** 只限制首页智能体 {@code POST /api/ai/assistant}。Redis 故障时放行，避免限流组件把助手打挂。 */
@Component
public class AiAssistantRateLimitInterceptor implements HandlerInterceptor {
  private final AiTokenBucket bucket;
  private final boolean enabled;

  public AiAssistantRateLimitInterceptor(
      AiTokenBucket bucket, @Value("${app.ai.rate-limit.enabled:true}") boolean enabled) {
    this.bucket = bucket;
    this.enabled = enabled;
  }

  @Override
  public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
      throws Exception {
    if (!enabled || !"POST".equalsIgnoreCase(request.getMethod())) return true;
    boolean allowed;
    try {
      allowed = bucket.tryAcquire(owner(request));
    } catch (DataAccessException ex) {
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
