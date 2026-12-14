package com.hengyuss.domain.task.service;

import com.hengyuss.domain.task.model.entity.TaskEntity;
import com.hengyuss.domain.task.repository.ITaskRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 批量持久化已经收到 RabbitMQ Publisher Confirm 的任务完成状态。
 *
 * <p>数据库 task 表仍然是可靠状态源。这个内存缓冲区只用于合并提交：
 * 进程在 Confirm 之后、批量落库之前宕机时，task 会保持 processing，
 * 租约过期后由现有补偿任务重新发布，消费者幂等负责吸收重复消息。</p>
 */
@Slf4j
@Component
public class TaskCompletionBatcher {

    @Resource
    private ITaskRepository taskRepository;

    @Value("${app.config.mq-task.completion-batch-enabled:true}")
    private boolean enabled;

    @Value("${app.config.mq-task.completion-batch-size:50}")
    private int batchSize;

    @Value("${app.config.mq-task.completion-flush-interval-ms:50}")
    private long flushIntervalMs;

    @Value("${app.config.mq-task.completion-buffer-capacity:5000}")
    private int bufferCapacity;

    @Value("${app.config.mq-task.completion-retry-delay-ms:1000}")
    private long retryDelayMs;

    @Value("${app.config.mq-task.completion-shutdown-timeout-ms:3000}")
    private long shutdownTimeoutMs;

    private final AtomicBoolean immediateFlushScheduled =
        new AtomicBoolean(false);
    private final ReentrantLock flushLock = new ReentrantLock();

    private volatile boolean accepting;
    private volatile long retryNotBeforeMs;
    private BlockingQueue<TaskEntity> pendingTasks;
    private ScheduledExecutorService flushExecutor;

    @PostConstruct
    public void start() {
        validateConfig();
        if (!enabled) {
            log.info("MQ任务完成批处理未启用，继续使用单条完成更新");
            return;
        }

        pendingTasks = new ArrayBlockingQueue<>(bufferCapacity);
        flushExecutor = Executors.newSingleThreadScheduledExecutor(
            new CompletionBatchThreadFactory());
        accepting = true;

        flushExecutor.scheduleWithFixedDelay(
            this::flushSafely,
            flushIntervalMs,
            flushIntervalMs,
            TimeUnit.MILLISECONDS);

        log.info(
            "MQ任务完成批处理已启动 batchSize:{} flushIntervalMs:{} bufferCapacity:{} retryDelayMs:{}",
            batchSize,
            flushIntervalMs,
            bufferCapacity,
            retryDelayMs);
    }

    /**
     * 把 Confirm 成功的任务放入有界缓冲区。
     *
     * @return true 表示已经接管完成落库；false 表示调用方应退化为单条更新
     */
    public boolean offer(TaskEntity taskEntity) {
        if (!enabled || !accepting) {
            return false;
        }

        TaskEntity completion = snapshot(taskEntity);
        boolean accepted = pendingTasks.offer(completion);
        if (!accepted) {
            log.warn(
                "MQ任务完成批处理缓冲区已满，退化为单条更新 taskId:{} messageId:{} capacity:{}",
                completion.getId(),
                completion.getMessageId(),
                bufferCapacity);
            return false;
        }

        if (pendingTasks.size() >= batchSize) {
            requestImmediateFlush();
        }
        return true;
    }

    private void flushSafely() {
        if (!enabled || null == pendingTasks || pendingTasks.isEmpty()) {
            return;
        }
        if (System.currentTimeMillis() < retryNotBeforeMs) {
            return;
        }

        flushOneBatch(false);
    }

    /**
     * @return true 表示本次没有失败；false 表示数据库异常且任务已重新入队
     */
    private boolean flushOneBatch(boolean ignoreRetryDelay) {
        if (!ignoreRetryDelay
            && System.currentTimeMillis() < retryNotBeforeMs) {
            return true;
        }
        if (!flushLock.tryLock()) {
            return true;
        }

        List<TaskEntity> batch = new ArrayList<>(batchSize);
        try {
            pendingTasks.drainTo(batch, batchSize);
            if (batch.isEmpty()) {
                return true;
            }

            int completed = taskRepository.completeClaimedTasks(batch);
            retryNotBeforeMs = 0L;

            if (completed != batch.size()) {
                log.warn(
                    "MQ任务批量完成存在CAS未命中 expected:{} actual:{}，未命中任务交给租约恢复",
                    batch.size(),
                    completed);
            } else {
                log.debug("MQ任务批量完成成功 count:{}", completed);
            }
            return true;
        } catch (RuntimeException exception) {
            int requeued = requeue(batch);
            retryNotBeforeMs = System.currentTimeMillis() + retryDelayMs;
            log.error(
                "MQ任务批量完成失败，已退避等待重试 batchSize:{} requeued:{} retryDelayMs:{}",
                batch.size(),
                requeued,
                retryDelayMs,
                exception);
            return false;
        } finally {
            flushLock.unlock();
            if (pendingTasks.size() >= batchSize
                && System.currentTimeMillis() >= retryNotBeforeMs) {
                requestImmediateFlush();
            }
        }
    }

    private int requeue(List<TaskEntity> batch) {
        int requeued = 0;
        for (TaskEntity taskEntity : batch) {
            if (pendingTasks.offer(taskEntity)) {
                requeued++;
            } else {
                log.error(
                    "MQ任务批量完成失败后重新入队被拒绝，等待租约恢复 taskId:{} messageId:{} ownerToken:{}",
                    taskEntity.getId(),
                    taskEntity.getMessageId(),
                    taskEntity.getOwnerToken());
            }
        }
        return requeued;
    }

    private void requestImmediateFlush() {
        if (null == flushExecutor
            || flushExecutor.isShutdown()
            || !immediateFlushScheduled.compareAndSet(false, true)) {
            return;
        }

        try {
            flushExecutor.execute(() -> {
                try {
                    flushSafely();
                } finally {
                    immediateFlushScheduled.set(false);
                    if (null != pendingTasks
                        && pendingTasks.size() >= batchSize
                        && System.currentTimeMillis() >= retryNotBeforeMs) {
                        requestImmediateFlush();
                    }
                }
            });
        } catch (RejectedExecutionException exception) {
            immediateFlushScheduled.set(false);
            log.warn("MQ任务完成批处理线程已停止，本次即时刷新请求被拒绝");
        }
    }

    @PreDestroy
    public void stop() {
        accepting = false;
        if (null == flushExecutor) {
            return;
        }

        flushExecutor.shutdown();
        try {
            flushExecutor.awaitTermination(
                shutdownTimeoutMs,
                TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }

        long deadline = System.currentTimeMillis() + shutdownTimeoutMs;
        while (!pendingTasks.isEmpty()
            && System.currentTimeMillis() < deadline) {
            if (!flushOneBatch(true)) {
                break;
            }
        }

        if (!pendingTasks.isEmpty()) {
            log.warn(
                "MQ任务完成批处理停机时仍有任务未落库，等待租约恢复 remaining:{}",
                pendingTasks.size());
        }
        flushExecutor.shutdownNow();
    }

    private TaskEntity snapshot(TaskEntity source) {
        if (null == source
            || null == source.getId()
            || null == source.getUserId()
            || source.getUserId().trim().isEmpty()
            || null == source.getOwnerToken()
            || source.getOwnerToken().trim().isEmpty()) {
            throw new IllegalArgumentException(
                "进入MQ任务完成批处理前必须具有taskId、userId和ownerToken");
        }

        TaskEntity snapshot = new TaskEntity();
        snapshot.setId(source.getId());
        snapshot.setUserId(source.getUserId());
        snapshot.setMessageId(source.getMessageId());
        snapshot.setOwnerToken(source.getOwnerToken());
        return snapshot;
    }

    private void validateConfig() {
        if (batchSize <= 0) {
            throw new IllegalArgumentException(
                "MQ任务完成批处理 batchSize 必须大于0");
        }
        if (bufferCapacity < batchSize) {
            throw new IllegalArgumentException(
                "MQ任务完成批处理 bufferCapacity 不能小于 batchSize");
        }
        if (flushIntervalMs <= 0
            || retryDelayMs <= 0
            || shutdownTimeoutMs <= 0) {
            throw new IllegalArgumentException(
                "MQ任务完成批处理时间参数必须大于0");
        }
    }

    private static class CompletionBatchThreadFactory
        implements ThreadFactory {

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(
                runnable,
                "mq-task-completion-batcher");
            thread.setDaemon(true);
            return thread;
        }
    }
}
