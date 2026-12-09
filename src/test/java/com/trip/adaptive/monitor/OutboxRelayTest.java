package com.trip.adaptive.monitor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trip.adaptive.domain.Enums;
import com.trip.adaptive.domain.ExternalEvent;
import com.trip.adaptive.domain.OutboxMessage;
import com.trip.adaptive.domain.OutboxMessage.Status;
import com.trip.adaptive.monitor.queue.EventIngestMessage;
import com.trip.adaptive.monitor.queue.EventIngestPublisher;
import com.trip.adaptive.monitor.queue.EventQueueNames;
import com.trip.adaptive.monitor.queue.OutboxRelay;
import com.trip.adaptive.repository.ExternalEventRepository;
import com.trip.adaptive.repository.OutboxMessageRepository;
import com.trip.adaptive.support.BrokerAvailability;

@SpringBootTest
@EnabledIf("com.trip.adaptive.support.BrokerAvailability#rabbit")
class OutboxRelayTest {
  @DynamicPropertySource
  static void broker(DynamicPropertyRegistry registry) {
    BrokerAvailability.registerRabbit(registry);
    // 定时补投由测试手动触发，避免后台 tick 和断言抢同一行。
    registry.add("app.mq.outbox-relay-delay-ms", () -> "3600000");
  }

  @Autowired OutboxRelay relay;
  @Autowired OutboxMessageRepository outbox;
  @Autowired ExternalEventRepository events;
  @Autowired ObjectMapper objectMapper;

  @Test
  void brokerDownLeavesPendingRowAndRelayDeliversAfterRecovery() throws Exception {
    String source = "outbox-test-" + System.nanoTime();
    ExternalEvent event = event(source, "暴雨", LocalDateTime.of(2026, 5, 1, 9, 0));

    // broker 连不上：写行成功、发送抛错，行留 PENDING。
    EventIngestPublisher broken = brokenPublisher();
    assertThatThrownBy(() -> broken.publishExternal(event)).isInstanceOf(RuntimeException.class);
    OutboxMessage row = rowFor(source);
    assertThat(row).isNotNull();
    assertThat(row.getStatus()).isEqualTo(Status.PENDING);

    // broker 已恢复（本测试的 broker 一直可用）：relay 补投，行变 SENT，事件只落库一次。
    relay.relay();
    assertThat(rowFor(source).getStatus()).isEqualTo(Status.SENT);
    assertThat(waitForEventRows(source, 1)).isEqualTo(1);

    // 再跑一轮 relay，不会重复投递。
    relay.relay();
    assertThat(waitForEventRows(source, 1)).isEqualTo(1);
    System.out.println(
        "MEASURE outbox broker-down-then-relay rows=1 status=SENT stored=1 broker="
            + BrokerAvailability.describe());
  }

  @Test
  void rowWrittenWithoutSendIsPickedUpByRelay() throws Exception {
    String source = "outbox-crash-" + System.nanoTime();
    ExternalEvent event = event(source, "暴雨", LocalDateTime.of(2026, 5, 1, 9, 0));

    // 模拟“写行后、发送前崩溃”：只写行，不发送。
    OutboxMessage row = new OutboxMessage();
    row.setExchange(EventQueueNames.EXCHANGE);
    row.setRoutingKey(EventQueueNames.ROUTING_MAIN);
    row.setPayload(objectMapper.writeValueAsString(EventIngestMessage.external(event)));
    row.setStatus(Status.PENDING);
    row.setAttemptCount(0);
    row.setNextAttemptAt(LocalDateTime.now());
    row.setCreatedAt(LocalDateTime.now());
    row.setUpdatedAt(LocalDateTime.now());
    outbox.save(row);

    relay.relay();
    assertThat(rowFor(source).getStatus()).isEqualTo(Status.SENT);
    assertThat(waitForEventRows(source, 1)).isEqualTo(1);
    System.out.println(
        "MEASURE outbox write-only-row-relayed rows=1 status=SENT stored=1 broker="
            + BrokerAvailability.describe());
  }

  private EventIngestPublisher brokenPublisher() {
    // 故意连一个不存在的端口，模拟 broker 挂掉；用 ::1 避免本机 IPv4 回环挂起。
    // Spring AMQP 要求 IPv6 地址加方括号。
    CachingConnectionFactory factory = new CachingConnectionFactory("[::1]", 1);
    factory.setConnectionTimeout(1000);
    RabbitTemplate template = new RabbitTemplate(factory);
    template.setMessageConverter(new Jackson2JsonMessageConverter(objectMapper));
    return new EventIngestPublisher(template, outbox, objectMapper);
  }

  private OutboxMessage rowFor(String source) {
    List<OutboxMessage> rows =
        outbox.findAll().stream().filter(r -> r.getPayload().contains(source)).toList();
    assertThat(rows).hasSize(1);
    return rows.get(0);
  }

  private long waitForEventRows(String source, long expected) throws Exception {
    long rows = 0;
    for (int i = 0; i < 50 && rows < expected; i++) {
      TimeUnit.MILLISECONDS.sleep(100);
      rows = events.findAll().stream().filter(saved -> source.equals(saved.getSource())).count();
    }
    return rows;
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
