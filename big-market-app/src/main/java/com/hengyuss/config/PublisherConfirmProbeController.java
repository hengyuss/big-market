package com.hengyuss.config;

import com.alibaba.fastjson.JSON;
import com.hengyuss.infrastructure.event.EventPublisher;
import com.hengyuss.types.event.BaseEvent;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import javax.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 仅用于开发环境验证 Publisher Confirm 与 mandatory return。
 */
@Slf4j
@RestController
@RequestMapping("/api/${app.config.api-version}/admin/mq/publisher-confirm")
@ConditionalOnProperty(
    prefix = "app.config",
    name = "publisher-confirm-probe-enabled",
    havingValue = "true")
public class PublisherConfirmProbeController {

    private static final String MISSING_ROUTING_KEY =
        "publisher_confirm_missing_queue";

    @Resource
    private EventPublisher eventPublisher;

    @Value("${spring.rabbitmq.topic.send_award}")
    private String sendAwardRoutingKey;

    @PostMapping("/routable")
    public ResponseEntity<Map<String, Object>> publishRoutable(
        @RequestHeader("X-Operator") String operator) {

        validateOperator(operator);
        return publishProbe(operator, sendAwardRoutingKey, true);
    }

    @PostMapping("/unroutable")
    public ResponseEntity<Map<String, Object>> publishUnroutable(
        @RequestHeader("X-Operator") String operator) {

        validateOperator(operator);
        return publishProbe(operator, MISSING_ROUTING_KEY, false);
    }

    private ResponseEntity<Map<String, Object>> publishProbe(
        String operator,
        String routingKey,
        boolean expectSuccess) {

        String messageId = "probe-" + UUID.randomUUID();
        String messageJson = buildProbeMessage(messageId);

        try {
            eventPublisher.publish(
                routingKey,
                messageId,
                messageJson);

            log.warn(
                "执行 Publisher Confirm 探针 operator:{} routingKey:{} messageId:{} confirmed:true",
                operator,
                routingKey,
                messageId);

            Map<String, Object> result = buildResult(
                messageId,
                routingKey,
                true,
                null);

            if (!expectSuccess) {
                result.put("warning", "不可路由消息意外发布成功");
                return ResponseEntity
                    .status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(result);
            }

            return ResponseEntity.ok(result);
        } catch (RuntimeException e) {
            log.warn(
                "Publisher Confirm 探针检测到发布失败 operator:{} routingKey:{} messageId:{} error:{}",
                operator,
                routingKey,
                messageId,
                e.getMessage());

            Map<String, Object> result = buildResult(
                messageId,
                routingKey,
                false,
                e.getMessage());

            if (expectSuccess) {
                return ResponseEntity
                    .status(HttpStatus.BAD_GATEWAY)
                    .body(result);
            }

            return ResponseEntity.ok(result);
        }
    }

    private String buildProbeMessage(String messageId) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("userId", "publisher-confirm-probe");
        data.put("orderId", messageId);
        data.put("awardId", -1);
        data.put("awardTitle", "publisher-confirm-probe");
        data.put("awardConfig", null);

        BaseEvent.EventMessage<Map<String, Object>> eventMessage =
            BaseEvent.EventMessage.<Map<String, Object>>builder()
                .id(messageId)
                .timestamp(new Date())
                .data(data)
                .build();

        return JSON.toJSONString(eventMessage);
    }

    private Map<String, Object> buildResult(
        String messageId,
        String routingKey,
        boolean confirmed,
        String error) {

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("messageId", messageId);
        result.put("routingKey", routingKey);
        result.put("confirmed", confirmed);
        if (null != error) {
            result.put("error", error);
        }
        return result;
    }

    private void validateOperator(String operator) {
        if (StringUtils.isBlank(operator)) {
            throw new IllegalArgumentException("X-Operator 不能为空");
        }
    }
}
