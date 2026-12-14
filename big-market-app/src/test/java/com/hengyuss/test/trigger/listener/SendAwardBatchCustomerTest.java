package com.hengyuss.test.trigger.listener;

import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hengyuss.domain.award.model.entity.DistributeAwardEntity;
import com.hengyuss.trigger.listener.SendAwardBatchCustomer;
import com.hengyuss.trigger.listener.SendAwardMessageProcessor;
import com.hengyuss.trigger.listener.SendAwardMessageProcessor.PreparedAwardMessage;
import com.rabbitmq.client.Channel;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.retry.backoff.NoBackOffPolicy;
import org.springframework.retry.policy.SimpleRetryPolicy;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.test.util.ReflectionTestUtils;

public class SendAwardBatchCustomerTest {

    @Test
    public void shouldAckEverySuccessfulMessageIndividually() throws Exception {
        SendAwardMessageProcessor processor = mock(SendAwardMessageProcessor.class);
        Channel channel = mock(Channel.class);
        SendAwardBatchCustomer customer = newCustomer(processor, 3);

        customer.listener(
            Arrays.asList(message(1L, "first"), message(2L, "second")),
            channel);

        verify(processor).process("first");
        verify(processor).process("second");
        verify(channel).basicAck(1L, false);
        verify(channel).basicAck(2L, false);
        verify(channel, never()).basicReject(1L, false);
        verify(channel, never()).basicReject(2L, false);
    }

    @Test
    public void shouldAckAfterTransientFailureIsRetriedSuccessfully() throws Exception {
        SendAwardMessageProcessor processor = mock(SendAwardMessageProcessor.class);
        Channel channel = mock(Channel.class);
        SendAwardBatchCustomer customer = newCustomer(processor, 3);

        doThrow(new IllegalStateException("temporary database failure"))
            .doNothing()
            .when(processor)
            .process("retry");

        customer.listener(Collections.singletonList(message(3L, "retry")), channel);

        verify(processor, times(2)).process("retry");
        verify(channel).basicAck(3L, false);
        verify(channel, never()).basicReject(3L, false);
    }

    @Test
    public void shouldRejectOnlyFailedMessageAndContinueTheBatch() throws Exception {
        SendAwardMessageProcessor processor = mock(SendAwardMessageProcessor.class);
        Channel channel = mock(Channel.class);
        SendAwardBatchCustomer customer = newCustomer(processor, 3);

        doThrow(new IllegalStateException("permanent database failure"))
            .when(processor)
            .process("failed");

        customer.listener(
            Arrays.asList(
                message(4L, "before"),
                message(5L, "failed"),
                message(6L, "after")),
            channel);

        verify(processor).process("before");
        verify(processor, times(3)).process("failed");
        verify(processor).process("after");
        verify(channel).basicAck(4L, false);
        verify(channel, never()).basicAck(5L, false);
        verify(channel).basicReject(5L, false);
        verify(channel).basicAck(6L, false);
    }

    @Test
    public void shouldAckAllMessagesAfterTransactionBatchSucceeds()
        throws Exception {
        SendAwardMessageProcessor processor = mock(SendAwardMessageProcessor.class);
        Channel channel = mock(Channel.class);
        SendAwardBatchCustomer customer = newCustomer(processor, 3);
        ReflectionTestUtils.setField(customer, "transactionBatchEnabled", true);

        PreparedAwardMessage first = prepared("message-1", "order-1", "user-1");
        PreparedAwardMessage second = prepared("message-2", "order-2", "user-2");
        when(processor.prepare("first")).thenReturn(first);
        when(processor.prepare("second")).thenReturn(second);

        customer.listener(
            Arrays.asList(message(7L, "first"), message(8L, "second")),
            channel);

        verify(processor).processBatch(anyList());
        verify(channel).basicAck(7L, false);
        verify(channel).basicAck(8L, false);
        verify(channel, never()).basicReject(7L, false);
        verify(channel, never()).basicReject(8L, false);
    }

    @Test
    public void shouldFallbackToIndividualMessagesAfterTransactionBatchFails()
        throws Exception {
        SendAwardMessageProcessor processor = mock(SendAwardMessageProcessor.class);
        Channel channel = mock(Channel.class);
        SendAwardBatchCustomer customer = newCustomer(processor, 3);
        ReflectionTestUtils.setField(customer, "transactionBatchEnabled", true);

        PreparedAwardMessage first = prepared("message-3", "order-3", "user-3");
        PreparedAwardMessage failed = prepared("message-4", "order-4", "user-4");
        when(processor.prepare("first")).thenReturn(first);
        when(processor.prepare("failed")).thenReturn(failed);
        doThrow(new IllegalStateException("batch database failure"))
            .when(processor)
            .processBatch(anyList());
        doThrow(new IllegalStateException("poison business message"))
            .when(processor)
            .process(failed);

        customer.listener(
            Arrays.asList(message(9L, "first"), message(10L, "failed")),
            channel);

        verify(processor, times(3)).processBatch(anyList());
        verify(processor).process(first);
        verify(processor, times(3)).process(failed);
        verify(channel).basicAck(9L, false);
        verify(channel).basicReject(10L, false);
    }

    private SendAwardBatchCustomer newCustomer(
        SendAwardMessageProcessor processor,
        int maxAttempts) {

        RetryTemplate retryTemplate = new RetryTemplate();
        retryTemplate.setRetryPolicy(new SimpleRetryPolicy(maxAttempts));
        retryTemplate.setBackOffPolicy(new NoBackOffPolicy());
        return new SendAwardBatchCustomer(processor, retryTemplate);
    }

    private Message message(long deliveryTag, String body) {
        MessageProperties properties = new MessageProperties();
        properties.setDeliveryTag(deliveryTag);
        return new Message(body.getBytes(StandardCharsets.UTF_8), properties);
    }

    private PreparedAwardMessage prepared(
        String messageId,
        String orderId,
        String userId) {
        DistributeAwardEntity entity = new DistributeAwardEntity();
        entity.setUserId(userId);
        entity.setOrderId(orderId);
        entity.setAwardId(101);
        entity.setAwardConfig("1,100");
        return new PreparedAwardMessage(messageId, orderId, 0L, entity);
    }
}
