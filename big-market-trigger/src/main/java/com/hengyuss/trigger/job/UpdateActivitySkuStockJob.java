package com.hengyuss.trigger.job;

import com.hengyuss.domain.activity.service.IRaffleActivitySkuStock;
import com.hengyuss.domain.activity.model.valobj.ActivitySkuStockTaskStatsVO;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.annotation.PostConstruct;
import javax.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component()
@ConditionalOnProperty(
    prefix = "app.config",
    name = "scheduled-jobs-enabled",
    havingValue = "true",
    matchIfMissing = true
)
public class UpdateActivitySkuStockJob {
    @Resource
    private IRaffleActivitySkuStock skuStock;

    @Value("${app.config.stock-sync.claim-batch-size:200}")
    private int claimBatchSize;

    @Value("${app.config.stock-sync.recover-batch-size:200}")
    private int recoverBatchSize;

    @Value("${app.config.stock-sync.sync-chunk-size:50}")
    private int syncChunkSize;

    @Value("${app.config.stock-sync.processing-lease-seconds:30}")
    private long processingLeaseSeconds;

    @Value("${app.config.stock-sync.full-batch-warning-rounds:3}")
    private int fullBatchWarningRounds;

    @Value("${app.config.stock-sync.slow-operation-threshold-ms:10}")
    private long slowOperationThresholdMillis;

    @Value("${app.config.stock-sync.backlog-warning-threshold:1000}")
    private long backlogWarningThreshold;

    private final AtomicInteger consecutiveFullClaimRounds = new AtomicInteger();
    private final AtomicInteger consecutiveFullRecoverRounds = new AtomicInteger();

    /**
     * 单个 SKU 连续失败达到 5 次后进入死信。
     */
    private static final int MAX_RETRY_COUNT = 5;

    /**
     * 最大重试间隔，避免故障 SKU 长时间高频冲击数据库。
     */
    private static final long MAX_RETRY_DELAY_MILLIS =
        TimeUnit.MINUTES.toMillis(5);

    private static final long RETRY_DELAY_MILLIS =
        TimeUnit.SECONDS.toMillis(10);

    @PostConstruct
    public void validateConfig() {
        requirePositive("claim-batch-size", claimBatchSize);
        requirePositive("recover-batch-size", recoverBatchSize);
        requirePositive("sync-chunk-size", syncChunkSize);
        requirePositive("processing-lease-seconds", processingLeaseSeconds);
        requirePositive("full-batch-warning-rounds", fullBatchWarningRounds);
        requirePositive("slow-operation-threshold-ms", slowOperationThresholdMillis);
        requirePositive("backlog-warning-threshold", backlogWarningThreshold);

        log.info(
            "库存同步任务配置加载完成 claimBatchSize:{} recoverBatchSize:{} syncChunkSize:{} processingLeaseSeconds:{} fullBatchWarningRounds:{} slowOperationThresholdMillis:{} backlogWarningThreshold:{}",
            claimBatchSize,
            recoverBatchSize,
            syncChunkSize,
            processingLeaseSeconds,
            fullBatchWarningRounds,
            slowOperationThresholdMillis,
            backlogWarningThreshold);
    }

    @Scheduled(cron = "${app.config.stock-sync.stats-cron:0/30 * * * * ?}")
    public void observeTaskStats() {
        try {
            ActivitySkuStockTaskStatsVO stats = skuStock.queryTaskStats();

            if (!stats.isEmpty()) {
                log.info(
                    "库存同步 Redis 协议状态 readyCount:{} processingOwnerCount:{} processingDeadlineCount:{} retryCount:{} deadCount:{}",
                    stats.getReadyCount(),
                    stats.getProcessingOwnerCount(),
                    stats.getProcessingDeadlineCount(),
                    stats.getRetryCount(),
                    stats.getDeadCount());
            }

            if (stats.hasLeaseMismatch()) {
                log.error(
                    "库存同步 Redis 协议状态不一致，owner 与 deadline 数量不相等 processingOwnerCount:{} processingDeadlineCount:{}",
                    stats.getProcessingOwnerCount(),
                    stats.getProcessingDeadlineCount());
            }

            if (stats.getReadyCount() >= backlogWarningThreshold) {
                log.warn(
                    "库存同步 Redis ready 积压超过阈值 readyCount:{} threshold:{}",
                    stats.getReadyCount(),
                    backlogWarningThreshold);
            }

            if (stats.getDeadCount() > 0) {
                log.warn(
                    "库存同步 Redis 存在待人工处理死信 deadCount:{}",
                    stats.getDeadCount());
            }
        } catch (Exception exception) {
            log.error("读取库存同步 Redis 协议状态失败", exception);
        }
    }

    @Scheduled(cron = "${app.config.stock-sync.cron:0/1 * * * * ?}")
    public void exec() {
        String token = UUID.randomUUID().toString();
        List<String> dirtyKeys = Collections.emptyList();

        try {
            long currentTimeMillis = System.currentTimeMillis();
            long recoverStartedNanos = System.nanoTime();

            long recoveredCount = skuStock.recoverExpiredDirtyKeys(
                currentTimeMillis,
                recoverBatchSize);

            long recoverCostNanos = System.nanoTime() - recoverStartedNanos;
            long claimStartedNanos = System.nanoTime();

            dirtyKeys = skuStock.claimDirtyKeys(
                claimBatchSize,
                token,
                currentTimeMillis + processingLeaseMillis());

            long claimCostNanos = System.nanoTime() - claimStartedNanos;

            observeRedisTaskRound(
                recoveredCount,
                recoverCostNanos,
                dirtyKeys.size(),
                claimCostNanos);

            for (int from = 0; from < dirtyKeys.size(); from += syncChunkSize) {
                int to = Math.min(
                    from + syncChunkSize,
                    dirtyKeys.size());

                List<String> chunk = new ArrayList<>(
                    dirtyKeys.subList(from, to));

                syncWithIsolation(token, chunk);
            }

        } catch (Exception e) {
            log.error("更新活动 SKU 库存失败", e);

            if (!dirtyKeys.isEmpty()) {
                try {
                    long retryAt =
                        System.currentTimeMillis() + RETRY_DELAY_MILLIS;

                    long rescheduledCount =
                        skuStock.rescheduleDirtyKeys(
                            token,
                            dirtyKeys,
                            retryAt);

                    log.warn(
                        "活动 SKU 库存同步失败，延迟重试 claimedCount:{} rescheduledCount:{}",
                        dirtyKeys.size(),
                        rescheduledCount);

                } catch (Exception rescheduleException) {
                    log.error(
                        "活动 SKU 库存同步失败，重新调度失败，等待原租约超时恢复",
                        rescheduleException);
                }
            }
        }
    }

    private void syncWithIsolation(
        String token,
        List<String> dirtyKeys) {

        if (dirtyKeys.isEmpty()) {
            return;
        }

        // 每次数据库操作前重新确认所有权并续租
        List<String> ownedKeys = skuStock.renewDirtyKeyLeases(
            token,
            dirtyKeys,
            System.currentTimeMillis() + processingLeaseMillis());

        if (ownedKeys.isEmpty()) {
            log.warn(
                "活动 SKU 库存同步跳过，当前任务已失去所有权 token:{} dirtyKeys:{}",
                token,
                dirtyKeys);
            return;
        }

        try {
            skuStock.syncRedisSkuStock(ownedKeys);

            long ackedCount =
                skuStock.ackDirtyKeys(token, ownedKeys);

            log.info(
                "活动 SKU 库存子批次同步成功 batchSize:{} ackedCount:{}",
                ownedKeys.size(),
                ackedCount);

        } catch (Exception e) {
            handleBatchFailure(token, ownedKeys, e);
        }
    }


    private void handleBatchFailure(
        String token,
        List<String> dirtyKeys,
        Exception exception) {

        // 连接失败、Redis 异常等系统性故障不适合递归拆分
        if (!isSplittableException(exception)) {
            rescheduleBatch(token, dirtyKeys, exception);
            return;
        }

        // 已经定位到单个异常 SKU
        if (dirtyKeys.size() == 1) {
            retrySingleDirtyKey(
                token,
                dirtyKeys.get(0),
                exception);
            return;
        }

        int middle = dirtyKeys.size() / 2;

        List<String> left = new ArrayList<>(
            dirtyKeys.subList(0, middle));

        List<String> right = new ArrayList<>(
            dirtyKeys.subList(middle, dirtyKeys.size()));

        log.warn(
            "活动 SKU 库存批次同步失败，拆分处理 batchSize:{} leftSize:{} rightSize:{}",
            dirtyKeys.size(),
            left.size(),
            right.size());

        syncWithIsolation(token, left);
        syncWithIsolation(token, right);
    }

    private void retrySingleDirtyKey(
        String token,
        String dirtyKey,
        Exception exception) {

        long retryCount =
            skuStock.incrementRetryCount(token, dirtyKey);

        // -1 表示执行失败处理前，租约已经转移给其他 Worker
        if (retryCount < 0) {
            log.warn(
                "单个 SKU 同步失败，但当前任务已失去所有权，不再修改任务状态 dirtyKey:{} token:{}",
                dirtyKey,
                token);
            return;
        }

        if (retryCount >= MAX_RETRY_COUNT) {
            String failureReason =
                buildFailureReason(exception);

            long deadLetteredCount =
                skuStock.deadLetterDirtyKey(
                    token,
                    dirtyKey,
                    failureReason,
                    System.currentTimeMillis());

            log.error(
                "单个 SKU 库存同步连续失败，已进入死信 dirtyKey:{} retryCount:{} deadLetteredCount:{} reason:{}",
                dirtyKey,
                retryCount,
                deadLetteredCount,
                failureReason,
                exception);

            return;
        }

        long retryDelayMillis =
            calculateRetryDelayMillis(retryCount);

        long retryAt =
            System.currentTimeMillis() + retryDelayMillis;

        long rescheduledCount =
            skuStock.rescheduleDirtyKeys(
                token,
                Collections.singletonList(dirtyKey),
                retryAt);

        log.error(
            "单个 SKU 库存同步失败，已延迟重试 dirtyKey:{} retryCount:{} retryDelayMillis:{} rescheduledCount:{}",
            dirtyKey,
            retryCount,
            retryDelayMillis,
            rescheduledCount,
            exception);
    }

    private long calculateRetryDelayMillis(long retryCount) {
        long delayMillis = RETRY_DELAY_MILLIS;

        // retryCount=1 时等待10秒，=2时20秒，以此类推
        for (long count = 1;
            count < retryCount && delayMillis < MAX_RETRY_DELAY_MILLIS;
            count++) {

            delayMillis = Math.min(
                delayMillis * 2,
                MAX_RETRY_DELAY_MILLIS);
        }

        return delayMillis;
    }

    private String buildFailureReason(Throwable throwable) {
        Throwable rootCause = throwable;

        while (null != rootCause.getCause()) {
            rootCause = rootCause.getCause();
        }

        String message = rootCause.getMessage();
        String reason =
            rootCause.getClass().getSimpleName()
                + (null == message ? "" : ": " + message);

        int maxLength = 500;
        return reason.length() <= maxLength
            ? reason
            : reason.substring(0, maxLength);
    }


    private void rescheduleBatch(
        String token,
        List<String> dirtyKeys,
        Exception exception) {

        long retryAt =
            System.currentTimeMillis() + RETRY_DELAY_MILLIS;

        long rescheduledCount =
            skuStock.rescheduleDirtyKeys(
                token,
                dirtyKeys,
                retryAt);

        log.error(
            "活动 SKU 库存同步失败，已延迟重试 batchSize:{} rescheduledCount:{}",
            dirtyKeys.size(),
            rescheduledCount,
            exception);
    }

    private boolean isSplittableException(Throwable throwable) {
        Throwable current = throwable;

        while (null != current) {
            if (current instanceof QueryTimeoutException
                || current instanceof CannotAcquireLockException) {
                return true;
            }

            if (current instanceof SQLException) {
                SQLException sqlException = (SQLException) current;

                // MySQL 1205：Lock wait timeout exceeded
                if (1205 == sqlException.getErrorCode()) {
                    return true;
                }
            }

            current = current.getCause();
        }

        return false;
    }

    private void observeRedisTaskRound(
        long recoveredCount,
        long recoverCostNanos,
        int claimedCount,
        long claimCostNanos) {

        long recoverCostMicros = TimeUnit.NANOSECONDS.toMicros(recoverCostNanos);
        long claimCostMicros = TimeUnit.NANOSECONDS.toMicros(claimCostNanos);

        if (recoveredCount > 0 || claimedCount > 0) {
            log.info(
                "库存同步 Redis 任务扫描 recoveredCount:{} recoverCostMicros:{} claimedCount:{} claimCostMicros:{}",
                recoveredCount,
                recoverCostMicros,
                claimedCount,
                claimCostMicros);
        }

        long slowThresholdNanos =
            TimeUnit.MILLISECONDS.toNanos(slowOperationThresholdMillis);

        if (recoverCostNanos >= slowThresholdNanos
            || claimCostNanos >= slowThresholdNanos) {
            log.warn(
                "库存同步 Redis 任务扫描耗时超过阈值 thresholdMillis:{} recoveredCount:{} recoverCostMicros:{} claimedCount:{} claimCostMicros:{}",
                slowOperationThresholdMillis,
                recoveredCount,
                recoverCostMicros,
                claimedCount,
                claimCostMicros);
        }

        observeFullBatch(
            "认领",
            claimedCount,
            claimBatchSize,
            consecutiveFullClaimRounds);

        observeFullBatch(
            "租约恢复",
            recoveredCount,
            recoverBatchSize,
            consecutiveFullRecoverRounds);
    }

    private void observeFullBatch(
        String phase,
        long processedCount,
        int batchSize,
        AtomicInteger consecutiveRounds) {

        if (processedCount < batchSize) {
            consecutiveRounds.set(0);
            return;
        }

        int rounds = consecutiveRounds.incrementAndGet();
        if (rounds == fullBatchWarningRounds || rounds % 30 == 0) {
            log.warn(
                "库存同步 Redis {}连续吃满批次，可能存在积压 batchSize:{} consecutiveRounds:{}",
                phase,
                batchSize,
                rounds);
        }
    }

    private long processingLeaseMillis() {
        return TimeUnit.SECONDS.toMillis(processingLeaseSeconds);
    }

    private void requirePositive(String propertyName, long value) {
        if (value <= 0) {
            throw new IllegalArgumentException(
                "app.config.stock-sync." + propertyName + " 必须大于 0");
        }
    }



}
