package com.trip.adaptive.monitor;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.trip.adaptive.domain.Enums;
import com.trip.adaptive.domain.ExternalEvent;
import com.trip.adaptive.monitor.queue.EventIngestPublisher;
import com.trip.adaptive.repository.ExternalEventRepository;
import com.trip.adaptive.support.TripFixture;
import com.trip.adaptive.support.TripFixture.Scene;

@SpringBootTest
class EventIngestQueueTest {
  @Autowired EventIngestPublisher publisher;
  @Autowired ExternalEventRepository events;
  @Autowired TripFixture fixture;

  @Test
  void duplicateExternalEventIsStoredOnce() throws Exception {
    Scene scene = fixture.votingScene();
    ExternalEvent event = new ExternalEvent();
    event.setTripId(scene.trip().getId());
    event.setSource("manual");
    event.setPlaceName("外滩");
    event.setStartTime(LocalDateTime.of(2026, 12, 26, 10, 0));
    event.setEndTime(LocalDateTime.of(2026, 12, 26, 18, 0));
    event.setTitle("封路");
    event.setEventType(Enums.EventType.TRAFFIC_CONTROL);
    event.setSeverity(Enums.Severity.HIGH);

    publisher.publishExternal(event);
    publisher.publishExternal(event);

    long deadline = System.currentTimeMillis() + 8000;
    while (System.currentTimeMillis() < deadline
        && !events.existsBySourceAndPlaceNameAndStartTimeAndTripId(
            "manual", "外滩", event.getStartTime(), scene.trip().getId())) {
      Thread.sleep(200);
    }
    Thread.sleep(800);
    long count =
        events.findByTripId(scene.trip().getId()).stream()
            .filter(item -> "manual".equals(item.getSource()) && "外滩".equals(item.getPlaceName()))
            .count();
    assertThat(count).isEqualTo(1);
  }
}
