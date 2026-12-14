package com.hengyuss.domain.task.service;


import com.hengyuss.domain.task.model.entity.TaskEntity;

import java.util.List;

public interface ITaskService {

    List<TaskEntity> queryNoSendMessageTaskList();

    /** 在调用方的业务事务中创建并认领新任务。 */
    void createClaimedTask(TaskEntity taskEntity);

    /** 业务事务提交后，直接发布已经认领的新任务。 */
    void publishClaimedTask(TaskEntity taskEntity);

    /** 按认领、发布、确认协议处理一条失败或租约过期的补偿任务。 */
    void processTask(TaskEntity taskEntity);

    /** 收敛当前分库中租约过期且次数耗尽的任务。 */
    int markExpiredExhaustedTasksDead();
}
