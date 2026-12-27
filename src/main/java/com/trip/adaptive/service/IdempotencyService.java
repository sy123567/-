package com.trip.adaptive.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trip.adaptive.domain.IdempotencyRecord;
import com.trip.adaptive.domain.IdempotencyRecord.Status;
import com.trip.adaptive.exception.ApiException;
import com.trip.adaptive.repository.IdempotencyRecordRepository;

@Service
public class IdempotencyService {
  private final IdempotencyRecordRepository records;
  private final ObjectMapper mapper;
  private final TransactionTemplate tx;
  private final long leaseMs;

  public IdempotencyService(
      IdempotencyRecordRepository records,
      ObjectMapper mapper,
      PlatformTransactionManager transactionManager,
      @Value("${app.idempotency.lease-ms:30000}") long leaseMs) {
    this.records = records;
    this.mapper = mapper;
    this.tx = new TransactionTemplate(transactionManager);
    this.leaseMs = Math.max(500, leaseMs);
  }

  public <T> T execute(
      Long userId,
      String endpoint,
      String idemKey,
      String requestBody,
      Class<T> type,
      Supplier<T> action) {
    if (idemKey == null || idemKey.isBlank()) {
      throw new ApiException(
          HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_REQUIRED", "缺少 Idempotency-Key");
    }
    if (idemKey.length() > 128) {
      throw new ApiException(
          HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_INVALID", "Idempotency-Key 过长");
    }
    String hash = sha256(requestBody == null ? "" : requestBody);
    Claim claim = claim(userId, endpoint, idemKey, hash);
    if (claim.replay() != null) {
      return read(claim.replay(), type);
    }
    try {
      return tx.execute(
          status -> {
            T result = action.get();
            complete(claim.id(), claim.token(), result);
            return result;
          });
    } catch (RuntimeException ex) {
      failOpen(claim.id(), claim.token());
      throw ex;
    }
  }

  public <T> T execute(
      Long userId,
      String endpoint,
      String idemKey,
      String requestBody,
      com.fasterxml.jackson.core.type.TypeReference<T> type,
      Supplier<T> action) {
    if (idemKey == null || idemKey.isBlank()) {
      throw new ApiException(
          HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_REQUIRED", "缺少 Idempotency-Key");
    }
    if (idemKey.length() > 128) {
      throw new ApiException(
          HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_INVALID", "Idempotency-Key 过长");
    }
    String hash = sha256(requestBody == null ? "" : requestBody);
    Claim claim = claim(userId, endpoint, idemKey, hash);
    if (claim.replay() != null) {
      return read(claim.replay(), type);
    }
    try {
      return tx.execute(
          status -> {
            T result = action.get();
            complete(claim.id(), claim.token(), result);
            return result;
          });
    } catch (RuntimeException ex) {
      failOpen(claim.id(), claim.token());
      throw ex;
    }
  }

  private Claim claim(Long userId, String endpoint, String idemKey, String hash) {
    try {
      return tx.execute(status -> doClaim(userId, endpoint, idemKey, hash));
    } catch (DataIntegrityViolationException ex) {
      return tx.execute(status -> doClaim(userId, endpoint, idemKey, hash));
    }
  }

  private Claim doClaim(Long userId, String endpoint, String idemKey, String hash) {
    IdempotencyRecord existing = records.findForUpdate(userId, endpoint, idemKey).orElse(null);
    LocalDateTime now = LocalDateTime.now();
    if (existing == null) {
      IdempotencyRecord created = new IdempotencyRecord();
      created.setUserId(userId);
      created.setEndpoint(endpoint);
      created.setIdemKey(idemKey);
      created.setRequestHash(hash);
      created.setStatus(Status.IN_PROGRESS);
      created.setOwnerToken(UUID.randomUUID().toString());
      created.setLeaseUntil(now.plusNanos(leaseMs * 1_000_000));
      created.setCreatedAt(now);
      created.setUpdatedAt(now);
      IdempotencyRecord saved = records.saveAndFlush(created);
      return new Claim(saved.getId(), saved.getOwnerToken(), null);
    }
    if (!hash.equals(existing.getRequestHash())) {
      throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED", "同一幂等键不能用于不同的请求内容");
    }
    if (existing.getStatus() == Status.COMPLETED) {
      return new Claim(existing.getId(), existing.getOwnerToken(), existing.getResponseBody());
    }
    if (existing.getLeaseUntil().isAfter(now)) {
      throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_IN_PROGRESS", "相同请求正在处理，请稍后重试");
    }
    existing.setOwnerToken(UUID.randomUUID().toString());
    existing.setLeaseUntil(now.plusNanos(leaseMs * 1_000_000));
    existing.setUpdatedAt(now);
    records.saveAndFlush(existing);
    return new Claim(existing.getId(), existing.getOwnerToken(), null);
  }

  private void complete(Long id, String token, Object result) {
    IdempotencyRecord record =
        records
            .findByIdForUpdate(id)
            .orElseThrow(() -> new IllegalStateException("idempotency row missing"));
    if (!token.equals(record.getOwnerToken()) || record.getStatus() != Status.IN_PROGRESS) {
      throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_TAKEOVER", "请求处理超时后已被接管，本次结果已丢弃");
    }
    record.setStatus(Status.COMPLETED);
    record.setResponseStatus(200);
    record.setResponseBody(write(result));
    record.setUpdatedAt(LocalDateTime.now());
    records.save(record);
  }

  private void failOpen(Long id, String token) {
    tx.executeWithoutResult(
        status -> {
          records
              .findByIdForUpdate(id)
              .filter(record -> token.equals(record.getOwnerToken()))
              .filter(record -> record.getStatus() == Status.IN_PROGRESS)
              .ifPresent(
                  record -> {
                    record.setLeaseUntil(LocalDateTime.now().minusSeconds(1));
                    record.setUpdatedAt(LocalDateTime.now());
                    records.save(record);
                  });
        });
  }

  private String write(Object value) {
    try {
      return mapper.writeValueAsString(value);
    } catch (JsonProcessingException ex) {
      throw new IllegalStateException("无法序列化幂等响应", ex);
    }
  }

  private <T> T read(String json, Class<T> type) {
    try {
      return mapper.readValue(json, type);
    } catch (JsonProcessingException ex) {
      throw new IllegalStateException("无法反序列化幂等响应", ex);
    }
  }

  private <T> T read(String json, com.fasterxml.jackson.core.type.TypeReference<T> type) {
    try {
      return mapper.readValue(json, type);
    } catch (JsonProcessingException ex) {
      throw new IllegalStateException("无法反序列化幂等响应", ex);
    }
  }

  static String sha256(String text) {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (Exception ex) {
      throw new IllegalStateException("无法计算请求摘要", ex);
    }
  }

  private record Claim(Long id, String token, String replay) {}
}
