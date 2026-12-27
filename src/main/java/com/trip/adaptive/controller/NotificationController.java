package com.trip.adaptive.controller;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.trip.adaptive.domain.User;
import com.trip.adaptive.domain.UserNotification;
import com.trip.adaptive.service.UserNotificationService;
import com.trip.adaptive.service.IdempotencyService;

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {
  private final UserNotificationService s;
  private final IdempotencyService idempotency;

  public NotificationController(UserNotificationService s, IdempotencyService idempotency) {
    this.s = s;
    this.idempotency = idempotency;
  }

  @GetMapping
  public List<NotificationView> list(Authentication authentication) {
    return s.list(currentUser(authentication)).stream().map(NotificationController::view).toList();
  }

  @PostMapping("/{id}/read")
  public NotificationView read(
      @PathVariable Long id,
      Authentication authentication,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey) {
    User me = currentUser(authentication);
    return idempotency.execute(
        me.getId(),
        "POST /api/notifications/" + id + "/read",
        idemKey,
        String.valueOf(id),
        NotificationView.class,
        () -> view(s.markRead(me, id)));
  }

  @PostMapping("/read-all")
  public void readAll(
      Authentication authentication,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey) {
    User me = currentUser(authentication);
    idempotency.execute(
        me.getId(),
        "POST /api/notifications/read-all",
        idemKey,
        "",
        Boolean.class,
        () -> {
          s.markAllRead(me);
          return true;
        });
  }

  @DeleteMapping("/{id}")
  public void delete(
      @PathVariable Long id,
      Authentication authentication,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey) {
    User me = currentUser(authentication);
    idempotency.execute(
        me.getId(),
        "DELETE /api/notifications/" + id,
        idemKey,
        String.valueOf(id),
        Boolean.class,
        () -> {
          s.delete(me, id);
          return true;
        });
  }

  @DeleteMapping
  public void clear(
      @RequestParam(name = "onlyRead", defaultValue = "false") boolean onlyRead,
      Authentication authentication,
      @RequestHeader(value = "Idempotency-Key", required = false) String idemKey) {
    User me = currentUser(authentication);
    idempotency.execute(
        me.getId(),
        "DELETE /api/notifications?onlyRead=" + onlyRead,
        idemKey,
        String.valueOf(onlyRead),
        Boolean.class,
        () -> {
          s.clear(me, onlyRead);
          return true;
        });
  }

  private static NotificationView view(UserNotification n) {
    return new NotificationView(
        n.getId(),
        n.getType(),
        n.getTitle(),
        n.getDetail(),
        n.isRead(),
        n.getTrip() == null ? null : n.getTrip().getId(),
        n.getCreatedAt());
  }

  private User currentUser(Authentication authentication) {
    return (User) authentication.getPrincipal();
  }

  public record NotificationView(
      Long id,
      String type,
      String title,
      String detail,
      boolean read,
      Long tripId,
      LocalDateTime createdAt) {}
}
