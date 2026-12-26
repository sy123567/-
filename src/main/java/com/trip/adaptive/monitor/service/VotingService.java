package com.trip.adaptive.monitor.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.trip.adaptive.domain.AlternativePlan;
import com.trip.adaptive.domain.ChangeLog;
import com.trip.adaptive.domain.Enums;
import com.trip.adaptive.domain.GroupMember;
import com.trip.adaptive.domain.ItineraryNode;
import com.trip.adaptive.domain.NodeChange;
import com.trip.adaptive.domain.PlanVote;
import com.trip.adaptive.domain.Trip;
import com.trip.adaptive.exception.BusinessException;
import com.trip.adaptive.exception.ResourceNotFoundException;
import com.trip.adaptive.repository.AlternativePlanRepository;
import com.trip.adaptive.repository.ChangeLogRepository;
import com.trip.adaptive.repository.GroupMemberRepository;
import com.trip.adaptive.repository.PlanVoteRepository;
import com.trip.adaptive.repository.TripRepository;

@Service
public class VotingService {
  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm");

  private final AlternativePlanRepository plans;
  private final GroupMemberRepository members;
  private final PlanVoteRepository votes;
  private final TripRepository trips;
  private final ChangeLogRepository logs;
  private final NotificationService notification;
  private final RouteRecalculationService routing;
  private final ImpactMatchingService impactMatching;
  private final TripMonitorGuard guard;

  public VotingService(
      AlternativePlanRepository p,
      GroupMemberRepository m,
      PlanVoteRepository v,
      TripRepository t,
      ChangeLogRepository l,
      NotificationService n,
      RouteRecalculationService routing,
      ImpactMatchingService impactMatching,
      TripMonitorGuard guard) {
    plans = p;
    members = m;
    votes = v;
    trips = t;
    logs = l;
    notification = n;
    this.routing = routing;
    this.impactMatching = impactMatching;
    this.guard = guard;
  }

  @Transactional
  public AlternativePlan start(Long id) {
    AlternativePlan p = lock(id);
    if (p.isArchived()) {
      throw new BusinessException("该方案已被新一轮方案取代，无法再发起投票");
    }
    if (p.getStatus() == Enums.PlanStatus.VOTING) {
      return p;
    }
    if (p.getStatus() != Enums.PlanStatus.PROPOSED) {
      throw new BusinessException("只有待决策方案可以发起投票");
    }
    plans
        .findByTripIdAndArchivedFalse(p.getTrip().getId())
        .forEach(
            x -> {
              if (x.getId().equals(id)) x.setStatus(Enums.PlanStatus.VOTING);
              else if (x.getStatus() == Enums.PlanStatus.VOTING)
                x.setStatus(Enums.PlanStatus.PROPOSED);
            });
    return p;
  }

  @Transactional
  public PlanVote vote(Long pid, Long mid, Enums.VoteChoice choice, String comment) {
    return vote(pid, mid, null, choice, comment);
  }

  @Transactional
  public PlanVote vote(
      Long pid, Long claimedMemberId, Long userId, Enums.VoteChoice choice, String comment) {
    AlternativePlan p = lock(pid);
    if (p.getStatus() != Enums.PlanStatus.VOTING) {
      throw new BusinessException("方案当前不在投票中");
    }
    GroupMember m =
        members.findById(claimedMemberId).orElseThrow(() -> new ResourceNotFoundException("成员不存在"));
    if (userId != null && (m.getUser() == null || !userId.equals(m.getUser().getId()))) {
      throw new com.trip.adaptive.exception.ForbiddenException("只能以当前登录用户的成员身份投票");
    }
    if (m.getGroup() == null
        || p.getTrip() == null
        || p.getTrip().getGroup() == null
        || !m.getGroup().getId().equals(p.getTrip().getGroup().getId())) {
      throw new BusinessException("该成员不属于此方案所在行程");
    }
    PlanVote v = votes.findByPlanIdAndMemberId(pid, claimedMemberId).orElseGet(PlanVote::new);
    v.setPlan(p);
    v.setMember(m);
    v.setChoice(choice);
    v.setComment(comment);
    return votes.save(v);
  }

  public List<PlanVote> votes(Long id) {
    return votes.findByPlanId(id);
  }

  @Transactional
  public Trip tally(Long id) {
    guard.assertHeld();
    AlternativePlan p = lock(id);
    if (p.getStatus() == Enums.PlanStatus.ACCEPTED) {
      return p.getTrip();
    }
    if (p.getStatus() != Enums.PlanStatus.VOTING) {
      throw new BusinessException("只有投票中的方案可以计票");
    }
    List<PlanVote> all = votes.findByPlanId(id);
    long approves = all.stream().filter(v -> v.getChoice() == Enums.VoteChoice.APPROVE).count();
    long rejects = all.stream().filter(v -> v.getChoice() == Enums.VoteChoice.REJECT).count();
    int total = p.getTrip().getGroup().getMembers().size();
    long cast = all.size();
    // 法定人数：需过半成员参与投票，否则维持投票中，等待更多人投票。
    if (total > 0 && cast * 2 < total) return p.getTrip();
    // 弃权不计入有效票；在有效票中赞成过半即通过。
    long effective = approves + rejects;
    boolean accepted = effective > 0 ? approves * 2 > effective : approves > 0;
    if (accepted) {
      p.setStatus(Enums.PlanStatus.ACCEPTED);
      p.getProposedNodeChanges()
          .forEach(
              c -> {
                ItineraryNode n = c.getOriginalNode();
                if (n == null) return;
                // 记录变更前快照，供后续「回退」恢复。
                c.setPrevName(n.getName());
                c.setPrevPlaceName(n.getPlaceName());
                c.setPrevLatitude(n.getLatitude());
                c.setPrevLongitude(n.getLongitude());
                c.setPrevStart(n.getPlannedStart());
                c.setPrevEnd(n.getPlannedEnd());
                c.setPrevCost(n.getCost());
                c.setPrevStatus(n.getStatus());
                c.setApplied(true);
                if (c.getChangeType() == Enums.ChangeType.REMOVE)
                  n.setStatus(Enums.NodeStatus.CANCELLED);
                else {
                  // 换地点后节点标题也要跟着换，否则行程里仍以原地点名示人。
                  if (c.getChangeType() == Enums.ChangeType.REPLACE && c.getNewPlaceName() != null)
                    n.setName(c.getNewPlaceName());
                  n.setPlaceName(c.getNewPlaceName());
                  if (c.getNewLatitude() != null) n.setLatitude(c.getNewLatitude());
                  if (c.getNewLongitude() != null) n.setLongitude(c.getNewLongitude());
                  n.setPlannedStart(c.getNewStart());
                  n.setPlannedEnd(c.getNewEnd());
                  n.setCost(c.getNewCost());
                  n.setStatus(Enums.NodeStatus.REPLACED);
                }
              });
      routing.recompute(p.getTrip()); // 节点地点/坐标变化后重算受影响路段
      // 同一轮的其余方案已失效：否决并归档，不再出现在可选方案里。
      plans.findByTripIdAndArchivedFalse(p.getTrip().getId()).stream()
          .filter(x -> !x.getId().equals(id))
          .forEach(
              x -> {
                x.setStatus(Enums.PlanStatus.REJECTED);
                x.setArchived(true);
              });
      ChangeLog l = new ChangeLog();
      l.setTrip(p.getTrip());
      l.setRelatedPlan(p);
      l.setExtraCost(p.getExtraCost());
      l.setRefundDeadline(LocalDateTime.now().plusHours(24));
      l.setType(Enums.ChangeLogType.APPLIED);
      l.setDescription("集体投票通过替代方案：" + p.getTitle());
      l.setDetails(details(p));
      logs.save(l);
      trips.save(p.getTrip());
      // 变更应用后按新节点重新监测：清除旧影响数据，影响改为指向变更后的时间/节点。
      impactMatching.assessTrip(p.getTrip().getId());
      notification.trip(p.getTrip().getId(), "plan-accepted", p);
    } else {
      // 已达法定人数但未获通过：否决该方案，群组可另选方案重新发起投票。
      p.setStatus(Enums.PlanStatus.REJECTED);
      notification.trip(p.getTrip().getId(), "plan-rejected", p);
    }
    return p.getTrip();
  }

  @Transactional
  public Trip revert(Long id) {
    guard.assertHeld();
    AlternativePlan p = lock(id);
    if (p.getStatus() != Enums.PlanStatus.ACCEPTED) {
      throw new BusinessException("只有已应用的方案才能回退");
    }
    p.getProposedNodeChanges()
        .forEach(
            c -> {
              if (!c.isApplied()) return;
              ItineraryNode n = c.getOriginalNode();
              if (n != null) {
                if (c.getPrevName() != null) n.setName(c.getPrevName());
                n.setPlaceName(c.getPrevPlaceName());
                n.setLatitude(c.getPrevLatitude());
                n.setLongitude(c.getPrevLongitude());
                n.setPlannedStart(c.getPrevStart());
                n.setPlannedEnd(c.getPrevEnd());
                n.setCost(c.getPrevCost());
                n.setStatus(c.getPrevStatus());
              }
              c.setApplied(false);
            });
    routing.recompute(p.getTrip()); // 节点恢复后重算路段
    // 回退后方案回到「待决策」，群组可重新发起投票。
    p.setStatus(Enums.PlanStatus.PROPOSED);
    ChangeLog l = new ChangeLog();
    l.setTrip(p.getTrip());
    l.setRelatedPlan(p);
    l.setExtraCost(BigDecimal.ZERO);
    l.setType(Enums.ChangeLogType.REVERTED);
    l.setDescription("已回退替代方案：" + p.getTitle() + "，行程已恢复到变更前");
    l.setDetails(details(p));
    logs.save(l);
    trips.save(p.getTrip());
    // 节点恢复后同步重算监测，影响回到恢复后的节点状态。
    impactMatching.assessTrip(p.getTrip().getId());
    notification.trip(p.getTrip().getId(), "plan-reverted", p);
    return p.getTrip();
  }

  /** 方案所属行程，用于在进入事务前先拿到该行程的监测互斥锁。 */
  @Transactional(readOnly = true)
  public Long tripIdOf(Long planId) {
    return get(planId).getTrip().getId();
  }

  private AlternativePlan get(Long id) {
    return plans.findById(id).orElseThrow(() -> new ResourceNotFoundException("方案不存在"));
  }

  private AlternativePlan lock(Long id) {
    return plans.findByIdForUpdate(id).orElseThrow(() -> new ResourceNotFoundException("方案不存在"));
  }

  /** 把方案的节点变更写成逐行明细，供变更记录直接展示“哪个节点、怎么变”。 */
  private String details(AlternativePlan p) {
    return p.getProposedNodeChanges().stream()
        .map(this::describe)
        .filter(line -> !line.isBlank())
        .collect(Collectors.joining("\n"));
  }

  private String describe(NodeChange c) {
    ItineraryNode node = c.getOriginalNode();
    String name = node == null ? "节点" : node.getName();
    String from = c.getPrevPlaceName() == null ? "原地点" : c.getPrevPlaceName();
    return switch (c.getChangeType()) {
      case REPLACE -> String.format("%s：%s → %s（换地点）", name, from, c.getNewPlaceName());
      case RESCHEDULE ->
          String.format(
              "%s：%s 时间顺延至 %s（改时间）",
              name, from, c.getNewStart() == null ? "待定" : TIME.format(c.getNewStart()));
      case REMOVE -> String.format("%s：%s（移除节点）", name, from);
      case ADD -> String.format("%s：新增 %s", name, c.getNewPlaceName());
    };
  }
}
