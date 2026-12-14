package com.hengyuss.trigger.listener.config;

import java.util.Collections;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.backoff.FixedBackOffPolicy;
import org.springframework.retry.policy.SimpleRetryPolicy;
import org.springframework.retry.support.RetryTemplate;

/** 只服务于send_award的批量监听容器，不改变其他RabbitMQ消费者。 */
@Configuration
@ConditionalOnExpression(
    "${app.config.send-award-consumer-enabled:true}"
        + " && ${app.config.send-award-batch-enabled:false}"
)
public class SendAwardBatchRabbitConfig {

    @Bean("sendAwardBatchContainerFactory")
    public SimpleRabbitListenerContainerFactory sendAwardBatchContainerFactory(
        ConnectionFactory connectionFactory,
        @Value("${app.config.send-award-batch-size:5}") int batchSize,
        @Value("${app.config.send-award-batch-prefetch:5}") int prefetch,
        @Value("${app.config.send-award-batch-receive-timeout-ms:20}")
            long receiveTimeoutMillis) {

        if (batchSize <= 0) {
            throw new IllegalArgumentException("send-award-batch-size必须大于0");
        }
        if (prefetch < batchSize) {
            throw new IllegalArgumentException(
                "send-award-batch-prefetch不能小于send-award-batch-size");
        }

        SimpleRabbitListenerContainerFactory factory =
            new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setBatchListener(true);
        factory.setConsumerBatchEnabled(true);
        factory.setBatchSize(batchSize);
        factory.setPrefetchCount(prefetch);
        factory.setReceiveTimeout(receiveTimeoutMillis);
        factory.setAcknowledgeMode(AcknowledgeMode.MANUAL);
        factory.setDefaultRequeueRejected(false);
        return factory;
    }

    @Bean("sendAwardRetryTemplate")
    public RetryTemplate sendAwardRetryTemplate(
        @Value("${app.config.send-award-retry-max-attempts:3}") int maxAttempts,
        @Value("${app.config.send-award-retry-interval-ms:1000}")
            long retryIntervalMillis) {

        if (maxAttempts <= 0) {
            throw new IllegalArgumentException(
                "send-award-retry-max-attempts必须大于0");
        }
        if (retryIntervalMillis < 0L) {
            throw new IllegalArgumentException(
                "send-award-retry-interval-ms不能小于0");
        }

        SimpleRetryPolicy retryPolicy = new SimpleRetryPolicy(
            maxAttempts,
            Collections.singletonMap(RuntimeException.class, true),
            true);

        FixedBackOffPolicy backOffPolicy = new FixedBackOffPolicy();
        backOffPolicy.setBackOffPeriod(retryIntervalMillis);

        RetryTemplate retryTemplate = new RetryTemplate();
        retryTemplate.setRetryPolicy(retryPolicy);
        retryTemplate.setBackOffPolicy(backOffPolicy);
        return retryTemplate;
    }
}
