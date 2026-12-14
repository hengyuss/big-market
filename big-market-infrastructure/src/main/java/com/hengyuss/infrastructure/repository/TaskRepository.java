package com.hengyuss.infrastructure.repository;

import cn.bugstack.middleware.db.router.strategy.IDBRouterStrategy;
import com.hengyuss.domain.task.model.entity.TaskEntity;
import com.hengyuss.domain.task.repository.ITaskRepository;
import com.hengyuss.infrastructure.dao.ITaskDao;
import com.hengyuss.infrastructure.dao.po.TaskPO;
import com.hengyuss.infrastructure.event.EventPublisher;
import org.springframework.stereotype.Repository;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Repository
public class TaskRepository implements ITaskRepository {

    private static final int EXPIRED_EXHAUSTED_TASK_BATCH_SIZE = 100;

    @Resource
    private ITaskDao taskDao;
    @Resource
    private EventPublisher eventPublisher;
    @Resource
    private IDBRouterStrategy dbRouter;


    @Override
    public List<TaskEntity> queryNoSendMessageTaskList() {
        List<TaskPO> tasks = taskDao.queryNoSendMessageTaskList();
        List<TaskEntity> taskEntities = new ArrayList<>(tasks.size());
        for (TaskPO task : tasks) {
            taskEntities.add(TaskEntityConverter.toEntity(task));
        }
        return taskEntities;
    }

    @Override
    public int insertClaimedTask(TaskEntity taskEntity,
                                 long leaseSeconds) {
        TaskPO task = new TaskPO();
        task.setUserId(taskEntity.getUserId());
        task.setTopic(taskEntity.getTopic());
        task.setMessageId(taskEntity.getMessageId());
        task.setMessage(taskEntity.getMessage());
        task.setState(taskEntity.getState());
        task.setOwnerToken(taskEntity.getOwnerToken());
        task.setAttemptCount(taskEntity.getAttemptCount());

        int inserted = taskDao.insertClaimedTask(task, leaseSeconds);
        taskEntity.setId(task.getId());
        return inserted;
    }

    @Override
    public void sendMessage(TaskEntity taskEntity) {
        eventPublisher.publish(
            taskEntity.getTopic(),
            taskEntity.getMessageId(),
            taskEntity.getMessage());
    }

    @Override
    public int claimTask(TaskEntity taskEntity,
                         long leaseSeconds,
                         int maxAttempts) {
        TaskPO taskReq = buildClaimedTaskRequest(taskEntity);
        return taskDao.claimTask(
            taskReq,
            leaseSeconds,
            maxAttempts);
    }

    @Override
    public int completeClaimedTask(TaskEntity taskEntity) {
        return taskDao.completeClaimedTask(
            buildClaimedTaskRequest(taskEntity));
    }

    @Override
    public int completeClaimedTasks(List<TaskEntity> taskEntities) {
        if (null == taskEntities || taskEntities.isEmpty()) {
            return 0;
        }

        Map<Integer, List<TaskPO>> tasksByDatabase =
            new LinkedHashMap<>();
        for (TaskEntity taskEntity : taskEntities) {
            TaskPO task = buildClaimedTaskRequest(taskEntity);
            int databaseIndex = calculateDatabaseIndex(
                taskEntity.getUserId());
            tasksByDatabase
                .computeIfAbsent(databaseIndex, ignored -> new ArrayList<>())
                .add(task);
        }

        int completed = 0;
        try {
            for (Map.Entry<Integer, List<TaskPO>> entry
                : tasksByDatabase.entrySet()) {
                List<TaskPO> tasks = entry.getValue();
                // 所有实例都按主键顺序更新，降低并发批次反向加锁导致死锁的概率。
                tasks.sort(Comparator.comparing(TaskPO::getId));

                dbRouter.setDBKey(entry.getKey());
                dbRouter.setTBKey(0);
                completed += taskDao.completeClaimedTasks(tasks);
                dbRouter.clear();
            }
            return completed;
        } finally {
            dbRouter.clear();
        }
    }

    @Override
    public int failClaimedTask(TaskEntity taskEntity,
                               int maxAttempts,
                               long retryDelaySeconds,
                               String lastError) {
        TaskPO taskReq = buildClaimedTaskRequest(taskEntity);
        taskReq.setLastError(lastError);
        return taskDao.failClaimedTask(
            taskReq,
            maxAttempts,
            retryDelaySeconds);
    }

    @Override
    public int markExpiredExhaustedTasksDead(int maxAttempts,
                                             String lastError) {
        List<Long> taskIds = taskDao.queryExpiredExhaustedTaskIdList(
            maxAttempts,
            EXPIRED_EXHAUSTED_TASK_BATCH_SIZE);

        int deadCount = 0;
        for (Long taskId : taskIds) {
            deadCount += taskDao.markExpiredExhaustedTaskDead(
                taskId,
                maxAttempts,
                lastError);
        }
        return deadCount;
    }

    private TaskPO buildClaimedTaskRequest(TaskEntity taskEntity) {
        TaskPO taskReq = new TaskPO();
        taskReq.setId(taskEntity.getId());
        taskReq.setUserId(taskEntity.getUserId());
        taskReq.setOwnerToken(taskEntity.getOwnerToken());
        return taskReq;
    }

    /**
     * 与 db-router-spring-boot-starter 1.0.2 的哈希路由算法保持一致。
     */
    private int calculateDatabaseIndex(String userId) {
        int databaseCount = dbRouter.dbCount();
        int tableCount = dbRouter.tbCount();
        int routingBucketCount = databaseCount * tableCount;
        int hash = userId.hashCode();
        int bucketIndex =
            (routingBucketCount - 1) & (hash ^ (hash >>> 16));
        return bucketIndex / tableCount + 1;
    }
}
