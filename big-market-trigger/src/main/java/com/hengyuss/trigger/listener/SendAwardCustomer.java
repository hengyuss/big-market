package com.hengyuss.trigger.listener;

import javax.annotation.Resource;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnExpression(
    "${app.config.send-award-consumer-enabled:true}"
        + " && !${app.config.send-award-batch-enabled:false}"
)
public class SendAwardCustomer {

    @Resource
    private SendAwardMessageProcessor messageProcessor;

    @RabbitListener(
        queues = "${spring.rabbitmq.topic.send_award}",
        concurrency = "${app.config.send-award-consumer-concurrency:1}"
    )
    public void listener(String message) {
        messageProcessor.process(message);
    }
}
