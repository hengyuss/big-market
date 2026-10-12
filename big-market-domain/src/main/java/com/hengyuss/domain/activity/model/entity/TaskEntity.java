package com.hengyuss.domain.activity.model.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 消息发送任务领域实体。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class TaskEntity {

    /** 消息主题 */
    private String topic;

    /** 消息主体 */
    private String message;

    /** 任务状态：create、completed、fail */
    private String state;

}
