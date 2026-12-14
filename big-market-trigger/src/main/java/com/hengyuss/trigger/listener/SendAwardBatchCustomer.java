package com.hengyuss.trigger.listener;

import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpIOException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Component;

/**
 * 发奖消息批量监听器的阶段A实现。
 *
 * <p>RabbitMQ一次最多交付一个小批次，但数据库业务仍逐条执行。每条消息只有在对应数据库
 * 事务成功后才单独ACK；重试耗尽的消息单独reject并进入现有DLQ。
 */
@Slf4j
@Component
@ConditionalOnExpression(
    "${app.config.send-award-consumer-enabled:true}"
        + " && ${app.config.send-award-batch-enabled:false}"
)
public class SendAwardBatchCustomer {

    private final SendAwardMessageProcessor messageProcessor;
    private final RetryTemplate retryTemplate;

    @Value("${app.config.send-award-transaction-batch-enabled:false}")
    private boolean transactionBatchEnabled;

    public SendAwardBatchCustomer(
        SendAwardMessageProcessor messageProcessor,
        @Qualifier("sendAwardRetryTemplate") RetryTemplate retryTemplate) {
        this.messageProcessor = messageProcessor;
        this.retryTemplate = retryTemplate;
    }

    @RabbitListener(
        queues = "${spring.rabbitmq.topic.send_award}",
        concurrency = "${app.config.send-award-consumer-concurrency:1}",
        containerFactory = "sendAwardBatchContainerFactory"
    )
    public void listener(List<Message> messages, Channel channel) {
        log.debug("收到发奖消息批次 size:{}", messages.size());

        if (transactionBatchEnabled) {
            processTransactionBatch(messages, channel);
            return;
        }

        for (Message message : messages) {
            long deliveryTag = message.getMessageProperties().getDeliveryTag();
            if (processWithRetry(message)) {
                acknowledge(channel, deliveryTag);
            } else {
                reject(channel, deliveryTag);
            }
        }
    }

    private void processTransactionBatch(
        List<Message> messages,
        Channel channel) {
        List<PreparedDelivery> preparedDeliveries =
            new ArrayList<>(messages.size());

        for (Message message : messages) {
            String payload =
                new String(message.getBody(), StandardCharsets.UTF_8);
            try {
                preparedDeliveries.add(
                    new PreparedDelivery(
                        message.getMessageProperties().getDeliveryTag(),
                        messageProcessor.prepare(payload)));
            } catch (RuntimeException e) {
                // 解析失败不能拖累同批合法消息，仍沿用阶段A的逐条重试和reject语义。
                long deliveryTag = message.getMessageProperties().getDeliveryTag();
                if (processWithRetry(message)) {
                    acknowledge(channel, deliveryTag);
                } else {
                    reject(channel, deliveryTag);
                }
            }
        }

        if (preparedDeliveries.isEmpty()) {
            return;
        }

        try {
            retryTemplate.execute(context -> {
                log.debug(
                    "执行发奖事务批次 attempt:{} batchSize:{}",
                    context.getRetryCount() + 1,
                    preparedDeliveries.size());
                messageProcessor.processBatch(preparedMessages(preparedDeliveries));
                return null;
            });
        } catch (RuntimeException e) {
            log.error(
                "发奖事务批次重试耗尽，降级逐条处理 batchSize:{}",
                preparedDeliveries.size(),
                e);
            processIndividually(preparedDeliveries, channel);
            return;
        }

        // ACK失败不能被当成数据库批次失败降级；直接抛出，让Broker重投未确认消息。
        for (PreparedDelivery preparedDelivery : preparedDeliveries) {
            acknowledge(channel, preparedDelivery.getDeliveryTag());
        }
    }

    private List<SendAwardMessageProcessor.PreparedAwardMessage> preparedMessages(
        List<PreparedDelivery> preparedDeliveries) {
        List<SendAwardMessageProcessor.PreparedAwardMessage> preparedMessages =
            new ArrayList<>(preparedDeliveries.size());
        for (PreparedDelivery preparedDelivery : preparedDeliveries) {
            preparedMessages.add(preparedDelivery.getPreparedAwardMessage());
        }
        return preparedMessages;
    }

    private void processIndividually(
        List<PreparedDelivery> preparedDeliveries,
        Channel channel) {
        for (PreparedDelivery preparedDelivery : preparedDeliveries) {
            if (processPreparedWithRetry(
                preparedDelivery.getPreparedAwardMessage())) {
                acknowledge(channel, preparedDelivery.getDeliveryTag());
            } else {
                reject(channel, preparedDelivery.getDeliveryTag());
            }
        }
    }

    private boolean processPreparedWithRetry(
        SendAwardMessageProcessor.PreparedAwardMessage preparedAwardMessage) {
        try {
            retryTemplate.execute(context -> {
                messageProcessor.process(preparedAwardMessage);
                return null;
            });
            return true;
        } catch (RuntimeException e) {
            log.error(
                "发奖消息逐条降级重试耗尽 messageId:{} orderId:{}",
                preparedAwardMessage.getMessageId(),
                preparedAwardMessage.getOrderId(),
                e);
            return false;
        }
    }

    private boolean processWithRetry(Message message) {
        String payload = new String(message.getBody(), StandardCharsets.UTF_8);

        try {
            retryTemplate.execute(context -> {
                log.debug(
                    "执行发奖消息 attempt:{} deliveryTag:{}",
                    context.getRetryCount() + 1,
                    message.getMessageProperties().getDeliveryTag());
                messageProcessor.process(payload);
                return null;
            });
            return true;
        } catch (RuntimeException e) {
            log.error(
                "发奖消息重试耗尽，准备进入DLQ deliveryTag:{} message:{}",
                message.getMessageProperties().getDeliveryTag(),
                payload,
                e);
            return false;
        }
    }

    private void acknowledge(Channel channel, long deliveryTag) {
        try {
            // multiple=false，只确认当前消息，不连带确认批次中的其他消息。
            channel.basicAck(deliveryTag, false);
        } catch (IOException e) {
            // 数据库可能已经提交；让未确认消息重投，再由业务幂等拦截。
            throw new AmqpIOException(e);
        }
    }

    private void reject(Channel channel, long deliveryTag) {
        try {
            // requeue=false，由send_award的死信配置路由到send_award_dlq。
            channel.basicReject(deliveryTag, false);
        } catch (IOException e) {
            throw new AmqpIOException(e);
        }
    }

    private static class PreparedDelivery {

        private final long deliveryTag;
        private final SendAwardMessageProcessor.PreparedAwardMessage
            preparedAwardMessage;

        private PreparedDelivery(
            long deliveryTag,
            SendAwardMessageProcessor.PreparedAwardMessage preparedAwardMessage) {
            this.deliveryTag = deliveryTag;
            this.preparedAwardMessage = preparedAwardMessage;
        }

        private long getDeliveryTag() {
            return deliveryTag;
        }

        private SendAwardMessageProcessor.PreparedAwardMessage
            getPreparedAwardMessage() {
            return preparedAwardMessage;
        }
    }
}
