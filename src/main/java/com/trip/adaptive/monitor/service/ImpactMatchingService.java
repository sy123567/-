package com.trip.adaptive.monitor.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.trip.adaptive.domain.Enums;
import com.trip.adaptive.domain.ExternalEvent;
import com.trip.adaptive.domain.ImpactAssessment;
import com.trip.adaptive.domain.ItineraryNode;
import com.trip.adaptive.domain.Trip;
import com.trip.adaptive.exception.ResourceNotFoundException;
import com.trip.adaptive.repository.ExternalEventRepository;
import com.trip.adaptive.repository.ImpactAssessmentRepository;
import com.trip.adaptive.repository.ItineraryNodeRepository;
import com.trip.adaptive.repository.TripRepository;

@Service
public class ImpactMatchingService {
  private final TripRepository trips;
  private final ExternalEventRepository events;
  private final ImpactAssessmentRepository assessments;
  private final ItineraryNodeRepository nodes;
  private final TripMonitorGuard guard;

  public ImpactMatchingService(
      TripRepository t,
      ExternalEventRepository e,
      ImpactAssessmentRepository a,
      ItineraryNodeRepository n,
      TripMonitorGuard guard) {
    trips = t;
    events = e;
    assessments = a;
    nodes = n;
    this.guard = guard;
  }

  @Transactional
  public List<ImpactAssessment> assessTrip(Long id) {
    guard.assertHeld();
    Trip t = trips.findById(id).orElseThrow(() -> new ResourceNotFoundException("行程不存在"));
    purgeStaleMonitorEvents(t);
    assessments.deleteAll(assessments.findByTripId(id));
    for (ItineraryNode n : t.getItineraryNodes()) {
      if (n.getStatus() == Enums.NodeStatus.AFFECTED) {
        n.setStatus(Enums.NodeStatus.PLANNED); // 事件消失后恢复,本轮命中的会再次标记
        nodes.save(n);
      }
    }
    List<ImpactAssessment> out = new ArrayList<>();
    // 与事件监测口径保持一致：监测页只展示 endTime 晚于当前时间的"活跃事件"，
    // 影响分析也必须用同一时间窗，否则会出现"监测看不到、影响分析却算进去"的不一致。
    for (ExternalEvent e : events.findByTripIdAndEndTimeAfter(id, LocalDateTime.now())) {
      for (ItineraryNode n : t.getItineraryNodes()) {
        if (n.getStatus() == Enums.NodeStatus.CANCELLED) {
          continue; // 已移除的节点不再监测
        }
        if (overlap(e, n)
            && distance(e.getLatitude(), e.getLongitude(), n.getLatitude(), n.getLongitude())
                <= e.getRadiusKm()) {
          ImpactAssessment a = new ImpactAssessment();
          a.setTrip(t);
          a.setEvent(e);
          a.setAffectedNode(n);
          a.setImpactLevel(level(e.getSeverity()));
          a.setRiskScore(base(e.getSeverity()));
          a.setDescription("事件与节点时间及地理范围重叠");
          n.setStatus(Enums.NodeStatus.AFFECTED);
          nodes.save(n);
          out.add(assessments.save(a));
        }
      }
    }
    return out;
  }

  /** 页面查询只读已有评估，避免 GET 请求触发删除、重算和节点状态写入。 */
  @Transactional(readOnly = true)
  public List<ImpactAssessment> currentAssessments(Long id) {
    if (!trips.existsById(id)) {
      throw new ResourceNotFoundException("行程不存在");
    }
    return assessments.findByTripId(id);
  }

  /**
   * 清理不再属于任何当前节点的监测事件。
   *
   * <p>天气/城市事件是按节点地点名拉取并落库的；节点被替代或移除后，旧地点的事件仍会留在库里，
   * 使得事件监测继续展示“原节点的天气”，甚至因半径重叠再次命中新节点，表现为“换地方后又出现旧的监测原因”。
   */
  private void purgeStaleMonitorEvents(Trip t) {
    Set<String> activePlaces = new HashSet<>();
    for (ItineraryNode n : t.getItineraryNodes()) {
      if (n.getStatus() == Enums.NodeStatus.CANCELLED) continue;
      if (n.getPlaceName() != null) activePlaces.add(n.getPlaceName());
    }
    for (ExternalEvent e : events.findByTripId(t.getId())) {
      if (!isMonitorGenerated(e.getSource())) continue;
      if (e.getPlaceName() != null && activePlaces.contains(e.getPlaceName())) continue;
      assessments.deleteByEvent_Id(e.getId());
      events.delete(e);
    }
  }

  private boolean isMonitorGenerated(String source) {
    return source != null
        && (source.startsWith("weathercn") || source.startsWith(CityEventProvider.SOURCE_PREFIX));
  }

  private boolean overlap(ExternalEvent e, ItineraryNode n) {
    return e.getStartTime().isBefore(n.getPlannedEnd())
        && e.getEndTime().isAfter(n.getPlannedStart());
  }

  private Enums.ImpactLevel level(Enums.Severity s) {
    return switch (s) {
      case LOW -> Enums.ImpactLevel.MINOR;
      case MEDIUM -> Enums.ImpactLevel.MODERATE;
      default -> Enums.ImpactLevel.SEVERE;
    };
  }

  private int base(Enums.Severity s) {
    return switch (s) {
      case LOW -> 25;
      case MEDIUM -> 50;
      case HIGH -> 75;
      case CRITICAL -> 95;
    };
  }

  public static double distance(double lat1, double lon1, double lat2, double lon2) {
    double r = 6371, dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
    double a =
        Math.sin(dLat / 2) * Math.sin(dLat / 2)
            + Math.cos(Math.toRadians(lat1))
                * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2)
                * Math.sin(dLon / 2);
    return r * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
  }
}
