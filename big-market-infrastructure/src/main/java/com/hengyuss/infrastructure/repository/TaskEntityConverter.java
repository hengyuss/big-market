package com.hengyuss.infrastructure.repository;

import com.hengyuss.domain.task.model.entity.TaskEntity;
import com.hengyuss.infrastructure.dao.po.TaskPO;

/**
 * task 持久化对象与补偿任务领域实体之间的包内转换器。
 */
final class TaskEntityConverter {

    private TaskEntityConverter() {
    }

    static TaskEntity toEntity(TaskPO task) {
        if (null == task.getId()) {
            throw new IllegalArgumentException(
                "持久化MQ任务缺少主键 messageId:" + task.getMessageId());
        }

        TaskEntity taskEntity = new TaskEntity();
        taskEntity.setId(task.getId());
        taskEntity.setUserId(task.getUserId());
        taskEntity.setTopic(task.getTopic());
        taskEntity.setMessageId(task.getMessageId());
        taskEntity.setMessage(task.getMessage());
        taskEntity.setState(task.getState());
        taskEntity.setOwnerToken(task.getOwnerToken());
        taskEntity.setLeaseUntil(task.getLeaseUntil());
        taskEntity.setAttemptCount(task.getAttemptCount());
        taskEntity.setNextRetryTime(task.getNextRetryTime());
        taskEntity.setLastError(task.getLastError());
        return taskEntity;
    }
}
