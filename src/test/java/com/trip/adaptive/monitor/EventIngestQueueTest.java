package com.trip.adaptive.monitor;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.trip.adaptive.domain.Enums;
import com.trip.adaptive.domain.ExternalEvent;
import com.trip.adaptive.monitor.queue.EventIngestMessage;
import com.trip.adaptive.monitor.queue.EventIngestPublisher;
import com.trip.adaptive.monitor.queue.EventQueueNames;
import com.trip.adaptive.repository.ExternalEventRepository;
import com.trip.adaptive.support.BrokerAvailability;

@SpringBootTest
@EnabledIf("com.trip.adaptive.support.BrokerAvailability#rabbit")
class EventIngestQueueTest {
  @DynamicPropertySource
  static void broker(DynamicPropertyRegistry registry) {
    BrokerAvailability.registerRabbit(registry);
  }

  @Autowired EventIngestPublisher publisher;
  @Autowired ExternalEventRepository events;
  @Autowired RabbitTemplate rabbitTemplate;

  @Test
  void duplicateEventIsStoredOnceAndPoisonGoesToDeadLetter() throws Exception {
    String source = "queue-test-" + System.nanoTime();
    LocalDateTime start = LocalDateTime.of(2026, 5, 1, 9, 0);
    ExternalEvent event = event(source, "暴雨", start);
    publisher.publishExternal(event);
    publisher.publishExternal(event(source, "暴雨", start));

    long rows = 0;
    for (int i = 0; i < 50 && rows < 1; i++) {
      TimeUnit.MILLISECONDS.sleep(100);
      rows = events.findAll().stream().filter(saved -> source.equals(saved.getSource())).count();
    }
    TimeUnit.MILLISECONDS.sleep(500);
    long afterWait =
        events.findAll().stream().filter(saved -> source.equals(saved.getSource())).count();
    assertThat(rows).isEqualTo(1);
    assertThat(afterWait).isEqualTo(1);

    publisher.publishExternal(event(source + "-poison", "__poison__", start.plusHours(1)));
    Object dead = null;
    for (int i = 0; i < 40 && dead == null; i++) {
      dead = rabbitTemplate.receiveAndConvert(EventQueueNames.DEAD_QUEUE, 500);
    }
    assertThat(dead).isInstanceOf(EventIngestMessage.class);
    EventIngestMessage poison = (EventIngestMessage) dead;
    assertThat(poison.event().getTitle()).isEqualTo("__poison__");
    assertThat(poison.attempt()).isGreaterThanOrEqualTo(3);
    System.out.println(
        "MEASURE mq-idempotent-rows="
            + afterWait
            + " poison-attempt="
            + poison.attempt()
            + " broker="
            + BrokerAvailability.describe());
  }

  private static ExternalEvent event(String source, String title, LocalDateTime start) {
    ExternalEvent event = new ExternalEvent();
    event.setEventType(Enums.EventType.WEATHER);
    event.setSeverity(Enums.Severity.HIGH);
    event.setTitle(title);
    event.setSource(source);
    event.setPlaceName("测试地点");
    event.setStartTime(start);
    event.setEndTime(start.plusHours(2));
    event.setTripId(9L);
    return event;
  }
}
