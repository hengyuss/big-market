package com.hengyuss.trigger.listener;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.TypeReference;
import com.hengyuss.domain.award.event.SendAwardMessageEvent;
import com.hengyuss.domain.award.model.entity.DistributeAwardEntity;
import com.hengyuss.domain.award.service.IAwardService;
import com.hengyuss.types.event.BaseEvent;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import javax.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 处理一条发奖消息中的业务逻辑，不负责RabbitMQ的ACK或重试。
 *
 * <p>单条监听器与批量监听器共用该处理器，避免两种消费模式出现业务行为差异。
 */
@Slf4j
@Component
public class SendAwardMessageProcessor {

    @Value("${spring.rabbitmq.topic.send_award}")
    private String topic;

    /** 仅用于开发环境故障注入，默认关闭。 */
    @Value("${app.config.send-award-simulated-delay-ms:0}")
    private long simulatedDelayMillis;

    /** 正常逐消息日志降为DEBUG，只为真正的慢消费保留WARN。 */
    @Value("${app.config.send-award-slow-threshold-ms:100}")
    private long slowThresholdMillis;

    @Resource
    private IAwardService awardService;

    public void process(String message) {
        PreparedAwardMessage preparedAwardMessage;
        try {
            preparedAwardMessage = prepare(message);
        } catch (RuntimeException e) {
            log.error(
                "用户奖品发送消息解析失败 topic:{} message:{}",
                topic,
                message,
                e);
            throw e;
        }
        process(preparedAwardMessage);
    }

    public PreparedAwardMessage prepare(String message) {
        BaseEvent.EventMessage<SendAwardMessageEvent.SendAwardMessage> eventMessage =
            JSON.parseObject(
                message,
                new TypeReference<BaseEvent.EventMessage<SendAwardMessageEvent.SendAwardMessage>>() {
                }.getType());

        if (null == eventMessage || null == eventMessage.getData()) {
            throw new IllegalArgumentException("发奖消息或data不能为空");
        }

        long receivedAt = System.currentTimeMillis();
        long deliveryLagMillis = -1L;
        Date eventTimestamp = eventMessage.getTimestamp();
        if (null != eventTimestamp) {
            deliveryLagMillis = Math.max(0L, receivedAt - eventTimestamp.getTime());
        }

        SendAwardMessageEvent.SendAwardMessage sendAwardMessage = eventMessage.getData();
        DistributeAwardEntity distributeAwardEntity = new DistributeAwardEntity();
        distributeAwardEntity.setUserId(sendAwardMessage.getUserId());
        distributeAwardEntity.setOrderId(sendAwardMessage.getOrderId());
        distributeAwardEntity.setAwardId(sendAwardMessage.getAwardId());
        distributeAwardEntity.setAwardConfig(sendAwardMessage.getAwardConfig());

        return new PreparedAwardMessage(
            eventMessage.getId(),
            sendAwardMessage.getOrderId(),
            deliveryLagMillis,
            distributeAwardEntity);
    }

    public void process(PreparedAwardMessage preparedAwardMessage) {
        long startedAt = System.currentTimeMillis();
        boolean success = false;

        try {
            simulateSlowConsumer();
            log.debug(
                "开始消费用户奖品发送消息 topic:{} messageId:{} orderId:{} deliveryLagMillis:{}",
                topic,
                preparedAwardMessage.getMessageId(),
                preparedAwardMessage.getOrderId(),
                preparedAwardMessage.getDeliveryLagMillis());

            awardService.distributeAward(
                preparedAwardMessage.getDistributeAwardEntity());
            success = true;
        } catch (RuntimeException e) {
            log.error(
                "用户奖品发送消息消费失败 topic:{} messageId:{} orderId:{}",
                topic,
                preparedAwardMessage.getMessageId(),
                preparedAwardMessage.getOrderId(),
                e);
            throw e;
        } finally {
            long processingElapsedMillis = System.currentTimeMillis() - startedAt;
            if (success && processingElapsedMillis >= slowThresholdMillis) {
                log.warn(
                    "用户奖品发送消息消费较慢 topic:{} messageId:{} orderId:{} deliveryLagMillis:{} processingElapsedMillis:{} thresholdMillis:{}",
                    topic,
                    preparedAwardMessage.getMessageId(),
                    preparedAwardMessage.getOrderId(),
                    preparedAwardMessage.getDeliveryLagMillis(),
                    processingElapsedMillis,
                    slowThresholdMillis);
            } else {
                log.debug(
                    "用户奖品发送消息消费结束 topic:{} messageId:{} orderId:{} success:{} deliveryLagMillis:{} processingElapsedMillis:{}",
                    topic,
                    preparedAwardMessage.getMessageId(),
                    preparedAwardMessage.getOrderId(),
                    success,
                    preparedAwardMessage.getDeliveryLagMillis(),
                    processingElapsedMillis);
            }
        }
    }

    public void processBatch(
        List<PreparedAwardMessage> preparedAwardMessages) {
        if (preparedAwardMessages.isEmpty()) {
            return;
        }

        long startedAt = System.currentTimeMillis();
        List<DistributeAwardEntity> distributeAwardEntities =
            new ArrayList<>(preparedAwardMessages.size());
        for (PreparedAwardMessage preparedAwardMessage : preparedAwardMessages) {
            simulateSlowConsumer();
            distributeAwardEntities.add(
                preparedAwardMessage.getDistributeAwardEntity());
        }

        try {
            awardService.distributeAwardBatch(distributeAwardEntities);
        } catch (RuntimeException e) {
            log.error(
                "用户奖品批量发放失败 topic:{} batchSize:{}",
                topic,
                preparedAwardMessages.size(),
                e);
            throw e;
        } finally {
            long elapsedMillis = System.currentTimeMillis() - startedAt;
            long batchSlowThresholdMillis =
                slowThresholdMillis * preparedAwardMessages.size();
            if (elapsedMillis >= batchSlowThresholdMillis) {
                log.warn(
                    "用户奖品批量发放较慢 topic:{} batchSize:{} elapsedMillis:{} thresholdMillis:{}",
                    topic,
                    preparedAwardMessages.size(),
                    elapsedMillis,
                    batchSlowThresholdMillis);
            } else {
                log.debug(
                    "用户奖品批量发放结束 topic:{} batchSize:{} elapsedMillis:{}",
                    topic,
                    preparedAwardMessages.size(),
                    elapsedMillis);
            }
        }
    }

    private void simulateSlowConsumer() {
        if (simulatedDelayMillis <= 0L) {
            return;
        }

        try {
            Thread.sleep(simulatedDelayMillis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("模拟发奖消费延迟被中断", e);
        }
    }

    public static class PreparedAwardMessage {

        private final String messageId;
        private final String orderId;
        private final long deliveryLagMillis;
        private final DistributeAwardEntity distributeAwardEntity;

        public PreparedAwardMessage(
            String messageId,
            String orderId,
            long deliveryLagMillis,
            DistributeAwardEntity distributeAwardEntity) {
            this.messageId = messageId;
            this.orderId = orderId;
            this.deliveryLagMillis = deliveryLagMillis;
            this.distributeAwardEntity = distributeAwardEntity;
        }

        public String getMessageId() {
            return messageId;
        }

        public String getOrderId() {
            return orderId;
        }

        public long getDeliveryLagMillis() {
            return deliveryLagMillis;
        }

        public DistributeAwardEntity getDistributeAwardEntity() {
            return distributeAwardEntity;
        }
    }
}
