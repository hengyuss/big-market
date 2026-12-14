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

    /** 任务状态：processing、completed、fail、dead */
    private String state;

    /** 本次处理尝试的所有者令牌 */
    private String ownerToken;

    /** 本次处理租约的到期时间 */
    private Date leaseUntil;

    /** 累计认领次数 */
    private Integer attemptCount;

    /** 下次允许重试的时间 */
    private Date nextRetryTime;

    /** 最近一次处理失败的错误摘要 */
    private String lastError;

    /** 创建时间 */
    private Date createTime;

    /** 更新时间 */
    private Date updateTime;

}
