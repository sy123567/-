package com.trip.adaptive.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.trip.adaptive.repository.TravelGuideRepository;

/** 攻略计数先写数据库。调用方处在事务里时，这里加入同一个事务，提交成功之后再删缓存。 */
@Service
public class GuideStatsPersistenceService {
  private final TravelGuideRepository guides;

  public GuideStatsPersistenceService(TravelGuideRepository guides) {
    this.guides = guides;
  }

  @Transactional
  public void persistReviews(Long guideId, int count) {
    guides
        .findById(guideId)
        .ifPresent(
            guide -> {
              guide.setReviews(Math.max(0, count));
              guides.save(guide);
            });
  }

  @Transactional
  public void persistSaves(Long guideId, int count) {
    guides
        .findById(guideId)
        .ifPresent(
            guide -> {
              guide.setSaves(Math.max(0, count));
              guides.save(guide);
            });
  }
}
