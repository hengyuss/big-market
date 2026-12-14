package com.hengyuss.domain.task.model.entity;

import lombok.Data;

import java.util.Date;

@Data
public class TaskEntity {
    private Long id;

    private String userId;

    private String topic;

    private String messageId;

    private String message;

    private String state;

    private String ownerToken;

    private Date leaseUntil;

    private Integer attemptCount;

    private Date nextRetryTime;

    private String lastError;
}
