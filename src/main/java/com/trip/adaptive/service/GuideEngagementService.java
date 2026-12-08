package com.trip.adaptive.service;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.trip.adaptive.cache.TtlJitter;
import com.trip.adaptive.domain.TravelGuide;
import com.trip.adaptive.repository.GuideCommentRepository;

/**
 * 攻略评论数/收藏数是读多写少的计数。
 *
 * <p>一致性策略是先更新数据库，事务提交后再删除缓存，并做一次延迟双删。不采用“先删缓存再更新数据库”：删完到提交之间的读会把旧值写回缓存。延迟第二次删除用来盖住“读到旧库、提交后回填”的窗口。延迟不是强一致，窗口大约是配置的几百毫秒；计数允许这个误差，换来的是读路径不再每次打库。
 */
@Service
public class GuideEngagementService {
  private static final String REVIEWS = "guide:reviews:";
  private static final String SAVES = "guide:saves:";
  private static final Duration COUNT_TTL = Duration.ofMinutes(30);

  private final StringRedisTemplate redis;
  private final GuideCommentRepository comments;
  private final GuideStatsPersistenceService persistence;
  private final long doubleDeleteDelayMs;
  private final ScheduledExecutorService scheduler =
      Executors.newSingleThreadScheduledExecutor(
          task -> {
            Thread thread = new Thread(task, "guide-cache-delete");
            thread.setDaemon(true);
            return thread;
          });

  public GuideEngagementService(
      StringRedisTemplate redis,
      GuideCommentRepository comments,
      GuideStatsPersistenceService persistence,
      @Value("${app.cache.double-delete-delay-ms:500}") long doubleDeleteDelayMs) {
    this.redis = redis;
    this.comments = comments;
    this.persistence = persistence;
    this.doubleDeleteDelayMs = doubleDeleteDelayMs;
  }

  public void decorate(TravelGuide guide) {
    guide.setReviews(reviewCount(guide));
    guide.setSaves(saveCount(guide));
  }

  public int reviewCount(TravelGuide guide) {
    return read(REVIEWS + guide.getId(), () -> (int) comments.countByGuideId(guide.getId()));
  }

  public int saveCount(TravelGuide guide) {
    return read(SAVES + guide.getId(), () -> guide.getSavedBy().size());
  }

  public void recordReview(Long guideId, int count) {
    persistence.persistReviews(guideId, count);
    evictAfterCommit(REVIEWS + guideId);
  }

  public int adjustSaves(TravelGuide guide, int delta) {
    // 调用方已经把这次收藏增减写进 savedBy。delta 保留原方法签名，计数以集合大小为准。
    int count = Math.max(0, guide.getSavedBy().size());
    persistence.persistSaves(guide.getId(), count);
    evictAfterCommit(SAVES + guide.getId());
    return count;
  }

  private int read(String key, IntSupplier fallback) {
    try {
      String value = redis.opsForValue().get(key);
      if (value == null) {
        int loaded = Math.max(0, fallback.getAsInt());
        redis.opsForValue().set(key, String.valueOf(loaded), TtlJitter.apply(COUNT_TTL, 0.2));
        return loaded;
      }
      return Integer.parseInt(value);
    } catch (DataAccessException | NumberFormatException exception) {
      return Math.max(0, fallback.getAsInt());
    }
  }

  private void evictAfterCommit(String key) {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              evictTwice(key);
            }
          });
      return;
    }
    evictTwice(key);
  }

  private void evictTwice(String key) {
    deleteQuiet(key);
    scheduler.schedule(
        () -> deleteQuiet(key), Math.max(0, doubleDeleteDelayMs), TimeUnit.MILLISECONDS);
  }

  private void deleteQuiet(String key) {
    try {
      redis.delete(key);
    } catch (DataAccessException ignored) {
      // 缓存删不掉时，下一次 TTL 到期后仍会回源数据库。
    }
  }
}
