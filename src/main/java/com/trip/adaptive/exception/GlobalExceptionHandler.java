package com.trip.adaptive.exception;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {
  private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  record ApiError(
      LocalDateTime timestamp,
      int status,
      String code,
      String error,
      String message,
      String path,
      String traceId,
      Map<String, String> fieldErrors) {}

  @ExceptionHandler(ResourceNotFoundException.class)
  ResponseEntity<ApiError> notFound(ResourceNotFoundException e, HttpServletRequest r) {
    return body(404, "NOT_FOUND", "Not Found", e.getMessage(), r, null);
  }

  @ExceptionHandler(ForbiddenException.class)
  ResponseEntity<ApiError> forbidden(ForbiddenException e, HttpServletRequest r) {
    return body(403, "FORBIDDEN", "Forbidden", e.getMessage(), r, null);
  }

  @ExceptionHandler(BusinessException.class)
  ResponseEntity<ApiError> business(BusinessException e, HttpServletRequest r) {
    return body(409, "BUSINESS_CONFLICT", "Business Conflict", e.getMessage(), r, null);
  }

  @ExceptionHandler(ApiException.class)
  ResponseEntity<ApiError> api(ApiException e, HttpServletRequest r) {
    return body(
        e.getStatus().value(),
        e.getCode(),
        e.getStatus().getReasonPhrase(),
        e.getMessage(),
        r,
        null);
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ResponseEntity<ApiError> invalid(MethodArgumentNotValidException e, HttpServletRequest r) {
    Map<String, String> fields = new HashMap<>();
    e.getBindingResult()
        .getFieldErrors()
        .forEach(x -> fields.put(x.getField(), x.getDefaultMessage()));
    return body(400, "VALIDATION_FAILED", "Bad Request", "请求参数校验失败", r, fields);
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ResponseEntity<ApiError> illegal(IllegalArgumentException e, HttpServletRequest r) {
    return body(400, "BAD_REQUEST", "Bad Request", e.getMessage(), r, null);
  }

  @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
  ResponseEntity<ApiError> optimistic(
      ObjectOptimisticLockingFailureException e, HttpServletRequest r) {
    log.warn("optimistic lock conflict path={}", r.getRequestURI());
    return body(409, "CONCURRENT_UPDATE", "Conflict", "数据已被其他请求更新，请重试", r, null);
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  ResponseEntity<ApiError> integrity(DataIntegrityViolationException e, HttpServletRequest r) {
    log.warn("data integrity violation path={}", r.getRequestURI(), e);
    return body(409, "DATA_CONFLICT", "Conflict", "写入冲突，请刷新后重试", r, null);
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<ApiError> generic(Exception e, HttpServletRequest r) {
    log.error("unhandled error path={}", r.getRequestURI(), e);
    return body(500, "INTERNAL_ERROR", "Internal Server Error", "服务内部错误", r, null);
  }

  private ResponseEntity<ApiError> body(
      int status,
      String code,
      String error,
      String message,
      HttpServletRequest request,
      Map<String, String> fieldErrors) {
    return ResponseEntity.status(status)
        .body(
            new ApiError(
                LocalDateTime.now(),
                status,
                code,
                error,
                message,
                request.getRequestURI(),
                MDC.get("traceId"),
                fieldErrors));
  }
}
