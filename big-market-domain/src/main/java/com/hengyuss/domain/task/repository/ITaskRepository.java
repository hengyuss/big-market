package com.hengyuss.domain.task.repository;

import com.hengyuss.domain.task.model.entity.TaskEntity;

import java.util.List;

public interface ITaskRepository {

    List<TaskEntity> queryNoSendMessageTaskList();

    /** 在当前业务事务中插入一条已经持有租约的新任务。 */
    int insertClaimedTask(TaskEntity taskEntity, long leaseSeconds);

    void sendMessage(TaskEntity taskEntity);

    /** 原子认领任务，返回数据库实际更新行数。 */
    int claimTask(TaskEntity taskEntity, long leaseSeconds, int maxAttempts);

    /** 仅由当前 owner 完成任务，返回数据库实际更新行数。 */
    int completeClaimedTask(TaskEntity taskEntity);

    /**
     * 按分库批量完成已经收到 Publisher Confirm 的任务。
     *
     * <p>实现必须继续校验 {@code id + userId + ownerToken + processing}，
     * 防止迟到的旧 owner 覆盖已经被重新认领的任务。</p>
     *
     * @return 所有分库实际更新的总行数
     */
    int completeClaimedTasks(List<TaskEntity> taskEntities);

    /** 仅由当前 owner 记录失败，返回数据库实际更新行数。 */
    int failClaimedTask(TaskEntity taskEntity,
                        int maxAttempts,
                        long retryDelaySeconds,
                        String lastError);

    /** 把当前分库中租约过期且次数耗尽的任务收敛到 dead。 */
    int markExpiredExhaustedTasksDead(int maxAttempts, String lastError);
}
