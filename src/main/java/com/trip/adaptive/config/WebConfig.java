package com.trip.adaptive.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import com.trip.adaptive.ai.AiAssistantRateLimitInterceptor;

@Configuration
public class WebConfig implements WebMvcConfigurer {
  private final AiAssistantRateLimitInterceptor rateLimit;

  public WebConfig(AiAssistantRateLimitInterceptor rateLimit) {
    this.rateLimit = rateLimit;
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry.addInterceptor(rateLimit).addPathPatterns("/api/ai/assistant");
  }

  @Override
  public void addCorsMappings(CorsRegistry registry) {
    registry
        .addMapping("/api/**")
        .allowedOriginPatterns("http://localhost:5173", "http://localhost:4173")
        .allowedMethods("*")
        .allowedHeaders("Authorization", "Content-Type");
  }
}
