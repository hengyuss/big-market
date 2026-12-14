package com.hengyuss.infrastructure.event;

import com.alibaba.fastjson.JSON;
import com.hengyuss.types.event.BaseEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;

@Slf4j
@Component
public class EventPublisher {

  @Autowired
  private RabbitTemplate rabbitTemplate;


  private static final long CONFIRM_TIMEOUT_SECONDS = 5L;

  public void publish(String topic, BaseEvent.EventMessage<?> eventMessage) {
    String messageJson = JSON.toJSONString(eventMessage);
    try {
      publishWithConfirm(topic, eventMessage.getId(), messageJson);
      log.debug("发送MQ消息 topic:{} message:{}", topic, messageJson);
    } catch (RuntimeException e) {
      log.error(
          "发送 MQ 消息失败 topic:{} messageId:{} message:{}",
          topic,
          eventMessage.getId(),
          messageJson,
          e);
      throw e;
    }
  }


  public void publish(
      String topic,
      String messageId,
      String messageJson) {

    try {
      publishWithConfirm(
          topic,
          messageId,
          messageJson);
    } catch (RuntimeException e) {
      log.error(
          "发送 MQ 消息失败 topic:{} messageId:{} message:{}",
          topic,
          messageId,
          messageJson,
          e);
      throw e;
    }
  }


  private void publishWithConfirm(String topic, String messageId, String messageJson) {
    CorrelationData correlationData = new CorrelationData(messageId);

    try {
      rabbitTemplate.convertAndSend(
          "",
          topic,
          messageJson,
          correlationData);
      CorrelationData.Confirm confirm =
          correlationData
              .getFuture()
              .get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
      //todo later modify to async
      if (!confirm.isAck()) {
        throw new IllegalStateException(
            "RabbitMQ 发布被 NACK，messageId:"
                + messageId
                + " reason:"
                + confirm.getReason());
      }

      ReturnedMessage returned = correlationData.getReturned();

      if (null != returned) {
        throw new IllegalStateException(
            "RabbitMQ 消息无法路由，messageId:"
                + messageId
                + " exchange:"
                + returned.getExchange()
                + " routingKey:"
                + returned.getRoutingKey()
                + " replyText:"
                + returned.getReplyText());
      }

      log.debug(
          "发送 MQ 消息并收到 Confirm topic:{} messageId:{}",
          topic,
          messageId);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();

      throw new IllegalStateException(
          "等待 RabbitMQ Confirm 被中断，messageId:"
              + messageId,
          e);

    } catch (ExecutionException | TimeoutException e) {
      throw new IllegalStateException(
          "等待 RabbitMQ Confirm 失败，messageId:"
              + messageId,
          e);
    }
  }
}
