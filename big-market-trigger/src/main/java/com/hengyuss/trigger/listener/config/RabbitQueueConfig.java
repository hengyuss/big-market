package com.hengyuss.trigger.listener.config;

import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitQueueConfig {


  @Bean
  public Queue sendAwardDeadLetterQueue(@Value("${spring.rabbitmq.topic.send_award_dlq}") String deadLetterQueue){
    return QueueBuilder.durable(deadLetterQueue).build();
  }

  @Bean
  public Queue sendAwardQueue(@Value("${spring.rabbitmq.topic.send_award}") String queueName, @Value("${spring.rabbitmq.topic.send_award_dlq}") String deadLetterQueue){
    return QueueBuilder.durable(queueName)
        .deadLetterExchange("")
        .deadLetterRoutingKey(deadLetterQueue)
        .build();
  }


  @Bean
  public Queue sendRebateDeadLetterQueue(
      @Value("${spring.rabbitmq.topic.send_rebate_dlq}")
      String sendRebateDlpTopic) {
    return QueueBuilder.durable(sendRebateDlpTopic).build();
  }

  @Bean
  public Queue sendRebateQueue(
      @Value("${spring.rabbitmq.topic.send_rebate}")
      String queueName,
      @Value("${spring.rabbitmq.topic.send_rebate_dlq}")
      String deadLetterQueue) {

    return QueueBuilder
        .durable(queueName)
        // 使用 RabbitMQ 默认交换机
        .deadLetterExchange("")
        // 死信通过队列名路由到死信队列
        .deadLetterRoutingKey(deadLetterQueue)
        .build();
  }

}
