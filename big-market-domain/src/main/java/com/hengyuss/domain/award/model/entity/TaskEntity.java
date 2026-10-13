package com.hengyuss.domain.award.model.entity;

import com.hengyuss.domain.award.event.SendAwardMessageEvent;
import com.hengyuss.domain.award.model.valobj.TaskStateVO;
import com.hengyuss.types.event.BaseEvent;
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

    private String userId;

    private String messageId;


    private BaseEvent.EventMessage<SendAwardMessageEvent.SendAwardMessage> message;

    private TaskStateVO state;

}
