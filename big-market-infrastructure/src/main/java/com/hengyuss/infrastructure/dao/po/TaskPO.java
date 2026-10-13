package com.hengyuss.infrastructure.dao.po;

import lombok.Data;

import java.util.Date;

/**
 * 消息发送任务持久化对象，对应表 task。
 */
@Data
public class TaskPO {

    /** 自增ID */
    private Long id;

    private String userId;

    private String messageId;

    /** 消息主题 */
    private String topic;

    /** 消息主体 */
    private String message;

    /** 任务状态：create、completed、fail */
    private String state;

    /** 创建时间 */
    private Date createTime;

    /** 更新时间 */
    private Date updateTime;

}
