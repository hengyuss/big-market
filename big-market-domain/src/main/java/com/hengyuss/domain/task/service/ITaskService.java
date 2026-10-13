package com.hengyuss.domain.task.service;


import com.hengyuss.domain.task.model.entity.TaskEntity;

import java.util.List;

public interface ITaskService {

    List<TaskEntity> queryNoSendMessageTaskList();

    void sendMessage(TaskEntity taskEntity);


    void updateTaskSendMessageCompleted(String userId, String messageId);

    void updateTaskSendMessageFail(String userId, String messageId);
}
