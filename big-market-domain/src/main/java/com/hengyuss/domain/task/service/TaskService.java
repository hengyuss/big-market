package com.hengyuss.domain.task.service;

import com.hengyuss.domain.task.model.entity.TaskEntity;
import com.hengyuss.domain.task.repository.ITaskRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import javax.annotation.Resource;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
public class TaskService implements ITaskService{

    private static final String TASK_STATE_PROCESSING = "processing";
    private static final int COMPLETE_MAX_ATTEMPTS = 3;
    private static final long COMPLETE_RETRY_INTERVAL_MS = 10L;

    @Resource
    private ITaskRepository taskRepository;
    @Resource
    private TaskCompletionBatcher taskCompletionBatcher;

    @Value("${server.port:unknown}")
    private String instanceId;

    @Value("${app.config.mq-task.lease-seconds:30}")
    private long leaseSeconds;

    @Value("${app.config.mq-task.max-attempts:3}")
    private int maxAttempts;

    @Value("${app.config.mq-task.retry-base-seconds:10}")
    private long retryBaseSeconds;

    @Value("${app.config.mq-task.retry-max-seconds:300}")
    private long retryMaxSeconds;

    @PostConstruct
    public void validateTaskProtocolConfig() {
        if (leaseSeconds <= 0) {
            throw new IllegalArgumentException("MQ task leaseSeconds 必须大于 0");
        }
        if (maxAttempts <= 0) {
            throw new IllegalArgumentException("MQ task maxAttempts 必须大于 0");
        }
        if (retryBaseSeconds <= 0 || retryMaxSeconds < retryBaseSeconds) {
            throw new IllegalArgumentException(
                "MQ task 重试配置非法，retryMaxSeconds 必须大于等于 retryBaseSeconds");
        }
    }

    @Override
    public List<TaskEntity> queryNoSendMessageTaskList() {
        return taskRepository.queryNoSendMessageTaskList();
    }

    @Override
    public void createClaimedTask(TaskEntity taskEntity) {
        validateNewTask(taskEntity);

        taskEntity.setState(TASK_STATE_PROCESSING);
        taskEntity.setOwnerToken(newOwnerToken());
        taskEntity.setAttemptCount(1);

        int inserted = taskRepository.insertClaimedTask(
            taskEntity,
            leaseSeconds);
        if (1 != inserted || null == taskEntity.getId()) {
            throw new IllegalStateException(
                "创建已认领MQ任务失败 messageId:"
                    + taskEntity.getMessageId()
                    + " affectedRows:"
                    + inserted);
        }
    }

    @Override
    public void publishClaimedTask(TaskEntity taskEntity) {
        if (null == taskEntity
            || null == taskEntity.getId()
            || !TASK_STATE_PROCESSING.equals(taskEntity.getState())
            || null == taskEntity.getOwnerToken()
            || taskEntity.getOwnerToken().trim().isEmpty()
            || null == taskEntity.getAttemptCount()
            || taskEntity.getAttemptCount() <= 0) {
            throw new IllegalArgumentException(
                "新MQ任务尚未完成事务内认领 messageId:"
                    + (null == taskEntity ? null : taskEntity.getMessageId()));
        }

        publishOwnedTask(taskEntity, taskEntity.getAttemptCount());
    }

    @Override
    public void processTask(TaskEntity taskEntity) {
        String ownerToken = newOwnerToken();
        taskEntity.setOwnerToken(ownerToken);

        int claimed = taskRepository.claimTask(
            taskEntity,
            leaseSeconds,
            maxAttempts);

        if (0 == claimed) {
            log.debug(
                "MQ任务认领失败，任务可能已被其他实例处理 messageId:{} taskId:{}",
                taskEntity.getMessageId(),
                taskEntity.getId());
            return;
        }
        if (1 != claimed) {
            throw new IllegalStateException(
                "MQ任务认领影响行数异常 messageId:"
                    + taskEntity.getMessageId()
                    + " affectedRows:"
                    + claimed);
        }

        int currentAttempt = null == taskEntity.getAttemptCount()
            ? 1
            : taskEntity.getAttemptCount() + 1;
        taskEntity.setAttemptCount(currentAttempt);

        log.info(
            "MQ任务认领成功 messageId:{} taskId:{} ownerToken:{} attempt:{} leaseSeconds:{}",
            taskEntity.getMessageId(),
            taskEntity.getId(),
            ownerToken,
            currentAttempt,
            leaseSeconds);

        publishOwnedTask(taskEntity, currentAttempt);
    }

    private void publishOwnedTask(TaskEntity taskEntity,
                                  int currentAttempt) {
        try {
            taskRepository.sendMessage(taskEntity);
        } catch (RuntimeException publishException) {
            recordPublishFailure(
                taskEntity,
                currentAttempt,
                publishException);
            return;
        }

        completePublishedTask(taskEntity, currentAttempt);
    }

    private String newOwnerToken() {
        return instanceId + ":" + UUID.randomUUID();
    }

    private void validateNewTask(TaskEntity taskEntity) {
        if (null == taskEntity
            || null == taskEntity.getUserId()
            || taskEntity.getUserId().trim().isEmpty()
            || null == taskEntity.getTopic()
            || taskEntity.getTopic().trim().isEmpty()
            || null == taskEntity.getMessageId()
            || taskEntity.getMessageId().trim().isEmpty()
            || null == taskEntity.getMessage()
            || taskEntity.getMessage().trim().isEmpty()) {
            throw new IllegalArgumentException("新MQ任务必要字段不能为空");
        }
    }

    @Override
    public int markExpiredExhaustedTasksDead() {
        return taskRepository.markExpiredExhaustedTasksDead(
            maxAttempts,
            "lease expired after max attempts");
    }

    private void completePublishedTask(TaskEntity taskEntity,
                                       int currentAttempt) {
        try {
            if (taskCompletionBatcher.offer(taskEntity)) {
                log.debug(
                    "MQ消息已Confirm，任务完成状态进入批处理 taskId:{} messageId:{} ownerToken:{} attempt:{}",
                    taskEntity.getId(),
                    taskEntity.getMessageId(),
                    taskEntity.getOwnerToken(),
                    currentAttempt);
                return;
            }
        } catch (RuntimeException enqueueException) {
            log.error(
                "MQ任务完成状态进入批处理失败，退化为单条更新 taskId:{} messageId:{} ownerToken:{}",
                taskEntity.getId(),
                taskEntity.getMessageId(),
                taskEntity.getOwnerToken(),
                enqueueException);
        }

        completePublishedTaskSynchronously(taskEntity, currentAttempt);
    }

    private void completePublishedTaskSynchronously(
        TaskEntity taskEntity,
        int currentAttempt) {
        for (int completeAttempt = 1;
             completeAttempt <= COMPLETE_MAX_ATTEMPTS;
             completeAttempt++) {
            try {
                int completed =
                    taskRepository.completeClaimedTask(taskEntity);
                if (1 == completed) {
                    log.debug(
                        "MQ任务发布并确认完成 messageId:{} taskId:{} ownerToken:{} attempt:{} completeAttempt:{}",
                        taskEntity.getMessageId(),
                        taskEntity.getId(),
                        taskEntity.getOwnerToken(),
                        currentAttempt,
                        completeAttempt);
                    return;
                }

                log.error(
                    "MQ消息已Confirm但任务完成更新失败，禁止回写fail messageId:{} taskId:{} ownerToken:{} affectedRows:{}",
                    taskEntity.getMessageId(),
                    taskEntity.getId(),
                    taskEntity.getOwnerToken(),
                    completed);
                return;
            } catch (PessimisticLockingFailureException lockException) {
                if (completeAttempt >= COMPLETE_MAX_ATTEMPTS) {
                    log.error(
                        "MQ消息已Confirm但任务完成更新锁重试耗尽，等待租约恢复 messageId:{} taskId:{} ownerToken:{} completeAttempt:{}",
                        taskEntity.getMessageId(),
                        taskEntity.getId(),
                        taskEntity.getOwnerToken(),
                        completeAttempt,
                        lockException);
                    return;
                }

                log.warn(
                    "MQ任务完成更新遇到瞬时锁冲突，准备重试 messageId:{} taskId:{} completeAttempt:{}",
                    taskEntity.getMessageId(),
                    taskEntity.getId(),
                    completeAttempt);

                try {
                    Thread.sleep(COMPLETE_RETRY_INTERVAL_MS);
                } catch (InterruptedException interruptedException) {
                    Thread.currentThread().interrupt();
                    log.error(
                        "MQ任务完成更新重试等待被中断 messageId:{} taskId:{}",
                        taskEntity.getMessageId(),
                        taskEntity.getId(),
                        interruptedException);
                    return;
                }
            } catch (RuntimeException nonLockException) {
                log.error(
                    "MQ消息已Confirm但任务完成落库发生非锁异常，等待租约恢复 messageId:{} taskId:{} ownerToken:{}",
                    taskEntity.getMessageId(),
                    taskEntity.getId(),
                    taskEntity.getOwnerToken(),
                    nonLockException);
                return;
            }
        }
    }

    private void recordPublishFailure(TaskEntity taskEntity,
                                      int currentAttempt,
                                      RuntimeException publishException) {
        boolean exhausted = currentAttempt >= maxAttempts;
        long retryDelaySeconds = exhausted
            ? 0L
            : calculateRetryDelaySeconds(currentAttempt);
        String lastError = buildErrorSummary(publishException);

        try {
            int failed = taskRepository.failClaimedTask(
                taskEntity,
                maxAttempts,
                retryDelaySeconds,
                lastError);

            if (1 == failed) {
                log.warn(
                    "MQ任务发布失败并记录状态 messageId:{} taskId:{} ownerToken:{} attempt:{} exhausted:{} retryDelaySeconds:{} error:{}",
                    taskEntity.getMessageId(),
                    taskEntity.getId(),
                    taskEntity.getOwnerToken(),
                    currentAttempt,
                    exhausted,
                    retryDelaySeconds,
                    lastError);
                return;
            }

            log.error(
                "MQ任务发布失败但状态更新被拒绝，任务可能已被其他实例接管 messageId:{} taskId:{} ownerToken:{} affectedRows:{}",
                taskEntity.getMessageId(),
                taskEntity.getId(),
                taskEntity.getOwnerToken(),
                failed,
                publishException);
        } catch (RuntimeException persistException) {
            log.error(
                "MQ任务发布失败且失败状态无法落库，等待租约恢复 messageId:{} taskId:{} ownerToken:{} publishError:{}",
                taskEntity.getMessageId(),
                taskEntity.getId(),
                taskEntity.getOwnerToken(),
                lastError,
                persistException);
        }
    }

    private long calculateRetryDelaySeconds(int currentAttempt) {
        long delaySeconds = retryBaseSeconds;
        for (int attempt = 1; attempt < currentAttempt; attempt++) {
            if (delaySeconds >= retryMaxSeconds / 2) {
                return retryMaxSeconds;
            }
            delaySeconds *= 2;
        }
        return Math.min(delaySeconds, retryMaxSeconds);
    }

    private String buildErrorSummary(RuntimeException exception) {
        String message = exception.getMessage();
        String summary;
        if (null == message || message.trim().isEmpty()) {
            summary = exception.getClass().getSimpleName();
        } else {
            summary = exception.getClass().getSimpleName() + ": " + message;
        }
        return summary.length() <= 512
            ? summary
            : summary.substring(0, 512);
    }
}
