package com.trip.adaptive.monitor.queue;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.fasterxml.jackson.databind.ObjectMapper;

@Configuration
@ConditionalOnProperty(name = "app.mq.enabled", havingValue = "true")
public class EventQueueConfig {
  @Bean
  public DirectExchange tripEventsExchange() {
    return new DirectExchange(EventQueueNames.EXCHANGE, true, false);
  }

  @Bean
  public Declarables eventQueues(
      DirectExchange tripEventsExchange, @Value("${app.mq.retry-ttl-ms:2000}") long retryTtlMs) {
    Queue main =
        QueueBuilder.durable(EventQueueNames.QUEUE)
            .withArgument("x-dead-letter-exchange", EventQueueNames.EXCHANGE)
            .withArgument("x-dead-letter-routing-key", EventQueueNames.ROUTING_DEAD)
            .build();
    Queue retry =
        QueueBuilder.durable(EventQueueNames.RETRY_QUEUE)
            .withArgument("x-dead-letter-exchange", EventQueueNames.EXCHANGE)
            .withArgument("x-dead-letter-routing-key", EventQueueNames.ROUTING_MAIN)
            .withArgument("x-message-ttl", retryTtlMs)
            .build();
    Queue dead = QueueBuilder.durable(EventQueueNames.DEAD_QUEUE).build();
    Binding mainBinding =
        BindingBuilder.bind(main).to(tripEventsExchange).with(EventQueueNames.ROUTING_MAIN);
    Binding retryBinding =
        BindingBuilder.bind(retry).to(tripEventsExchange).with(EventQueueNames.ROUTING_RETRY);
    Binding deadBinding =
        BindingBuilder.bind(dead).to(tripEventsExchange).with(EventQueueNames.ROUTING_DEAD);
    return new Declarables(main, retry, dead, mainBinding, retryBinding, deadBinding);
  }

  @Bean
  public Jackson2JsonMessageConverter eventMessageConverter(ObjectMapper objectMapper) {
    return new Jackson2JsonMessageConverter(objectMapper);
  }

  @Bean
  public RabbitTemplate rabbitTemplate(
      org.springframework.amqp.rabbit.connection.ConnectionFactory connectionFactory,
      Jackson2JsonMessageConverter eventMessageConverter) {
    RabbitTemplate template = new RabbitTemplate(connectionFactory);
    template.setMessageConverter(eventMessageConverter);
    template.setMandatory(true);
    template.setConfirmCallback((correlation, ack, cause) -> {});
    template.setReturnsCallback(returned -> {});
    return template;
  }
}
