package com.hengyuss.trigger.job;

import com.hengyuss.domain.strategy.model.vo.StrategyAwardStockTaskStatsVO;
import com.hengyuss.domain.strategy.service.IRaffleStock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.annotation.PostConstruct;
import javax.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 将 Redis 中的策略奖品实时库存最终同步到 MySQL。
 *
 * <p>任务采用 ready/processing 两阶段协议，允许数据库同步和 ACK 重复执行；
 * MySQL 使用只减不增的幂等更新保证重复执行安全。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(
    prefix = "app.config",
    name = "scheduled-jobs-enabled",
    havingValue = "true",
    matchIfMissing = true
)
public class UpdateAwardStockJob {

    private static final int MAX_RETRY_COUNT = 5;
    private static final long RETRY_DELAY_MILLIS = TimeUnit.SECONDS.toMillis(10);
    private static final long MAX_RETRY_DELAY_MILLIS = TimeUnit.MINUTES.toMillis(5);

    @Resource
    private IRaffleStock raffleStock;

    @Value("${app.config.award-stock-sync.claim-batch-size:200}")
    private int claimBatchSize;

    @Value("${app.config.award-stock-sync.recover-batch-size:200}")
    private int recoverBatchSize;

    @Value("${app.config.award-stock-sync.sync-chunk-size:50}")
    private int syncChunkSize;

    @Value("${app.config.award-stock-sync.processing-lease-seconds:30}")
    private long processingLeaseSeconds;

    @Value("${app.config.award-stock-sync.backlog-warning-threshold:1000}")
    private long backlogWarningThreshold;

    @PostConstruct
    public void validateConfig() {
        requirePositive("claim-batch-size", claimBatchSize);
        requirePositive("recover-batch-size", recoverBatchSize);
        requirePositive("sync-chunk-size", syncChunkSize);
        requirePositive("processing-lease-seconds", processingLeaseSeconds);
        requirePositive("backlog-warning-threshold", backlogWarningThreshold);
    }

    @Scheduled(cron = "${app.config.award-stock-sync.stats-cron:0/30 * * * * ?}")
    public void observeTaskStats() {
        try {
            StrategyAwardStockTaskStatsVO stats = raffleStock.queryTaskStats();
            if (!stats.isEmpty()) {
                log.info(
                    "奖品库存同步 Redis 协议状态 readyCount:{} processingOwnerCount:{} processingDeadlineCount:{} retryCount:{} deadCount:{}",
                    stats.getReadyCount(),
                    stats.getProcessingOwnerCount(),
                    stats.getProcessingDeadlineCount(),
                    stats.getRetryCount(),
                    stats.getDeadCount());
            }
            if (stats.hasLeaseMismatch()) {
                log.error(
                    "奖品库存同步租约状态不一致 ownerCount:{} deadlineCount:{}",
                    stats.getProcessingOwnerCount(),
                    stats.getProcessingDeadlineCount());
            }
            if (stats.getReadyCount() >= backlogWarningThreshold) {
                log.warn(
                    "奖品库存同步 ready 积压超过阈值 readyCount:{} threshold:{}",
                    stats.getReadyCount(),
                    backlogWarningThreshold);
            }
            if (stats.getDeadCount() > 0) {
                log.warn("奖品库存同步存在待人工处理死信 deadCount:{}", stats.getDeadCount());
            }
        } catch (Exception exception) {
            log.error("读取奖品库存同步协议状态失败", exception);
        }
    }

    @Scheduled(cron = "${app.config.award-stock-sync.cron:0/1 * * * * ?}")
    public void exec() {
        String token = UUID.randomUUID().toString();
        List<String> dirtyKeys = Collections.emptyList();

        try {
            long currentTimeMillis = System.currentTimeMillis();
            long recoveredCount = raffleStock.recoverExpiredDirtyKeys(
                currentTimeMillis,
                recoverBatchSize);

            dirtyKeys = raffleStock.claimDirtyKeys(
                claimBatchSize,
                token,
                currentTimeMillis + processingLeaseMillis());

            if (recoveredCount > 0 || !dirtyKeys.isEmpty()) {
                log.info(
                    "奖品库存同步扫描 recoveredCount:{} claimedCount:{}",
                    recoveredCount,
                    dirtyKeys.size());
            }

            for (int from = 0; from < dirtyKeys.size(); from += syncChunkSize) {
                int to = Math.min(from + syncChunkSize, dirtyKeys.size());
                syncWithIsolation(
                    token,
                    new ArrayList<>(dirtyKeys.subList(from, to)));
            }
        } catch (Exception exception) {
            log.error("奖品库存同步任务执行失败", exception);
            rescheduleSafely(token, dirtyKeys, exception);
        }
    }

    private void syncWithIsolation(String token, List<String> dirtyKeys) {
        if (dirtyKeys.isEmpty()) return;

        List<String> ownedKeys = raffleStock.renewDirtyKeyLeases(
            token,
            dirtyKeys,
            System.currentTimeMillis() + processingLeaseMillis());

        if (ownedKeys.isEmpty()) {
            log.warn(
                "奖品库存同步跳过，当前 Worker 已失去所有权 token:{} dirtyKeys:{}",
                token,
                dirtyKeys);
            return;
        }

        try {
            raffleStock.syncRedisStock(ownedKeys);
            long ackedCount = raffleStock.ackDirtyKeys(token, ownedKeys);
            if (ackedCount != ownedKeys.size()) {
                log.warn(
                    "奖品库存同步完成但 ACK 数量不一致 batchSize:{} ackedCount:{}",
                    ownedKeys.size(),
                    ackedCount);
            } else {
                log.info("奖品库存同步成功 batchSize:{}", ownedKeys.size());
            }
        } catch (Exception exception) {
            handleBatchFailure(token, ownedKeys, exception);
        }
    }

    private void handleBatchFailure(
        String token,
        List<String> dirtyKeys,
        Exception exception) {
        if (isSystemicFailure(exception)) {
            rescheduleBatch(token, dirtyKeys, exception);
            return;
        }

        if (dirtyKeys.size() == 1) {
            retrySingleDirtyKey(token, dirtyKeys.get(0), exception);
            return;
        }

        int middle = dirtyKeys.size() / 2;
        List<String> left = new ArrayList<>(dirtyKeys.subList(0, middle));
        List<String> right = new ArrayList<>(dirtyKeys.subList(middle, dirtyKeys.size()));

        log.warn(
            "奖品库存批次同步失败，拆分定位异常任务 batchSize:{} leftSize:{} rightSize:{}",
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
        long retryCount = raffleStock.incrementRetryCount(token, dirtyKey);
        if (retryCount < 0) {
            log.warn(
                "奖品库存同步失败但已失去任务所有权 dirtyKey:{} token:{}",
                dirtyKey,
                token);
            return;
        }

        if (retryCount >= MAX_RETRY_COUNT) {
            String reason = buildFailureReason(exception);
            long deadLetteredCount = raffleStock.deadLetterDirtyKey(
                token,
                dirtyKey,
                reason,
                System.currentTimeMillis());
            log.error(
                "奖品库存同步连续失败，已进入死信 dirtyKey:{} retryCount:{} deadLetteredCount:{} reason:{}",
                dirtyKey,
                retryCount,
                deadLetteredCount,
                reason,
                exception);
            return;
        }

        long retryDelayMillis = calculateRetryDelayMillis(retryCount);
        long retryAtMillis = System.currentTimeMillis() + retryDelayMillis;
        long rescheduledCount = raffleStock.rescheduleDirtyKeys(
            token,
            Collections.singletonList(dirtyKey),
            retryAtMillis);

        log.error(
            "奖品库存同步失败，已延迟重试 dirtyKey:{} retryCount:{} retryDelayMillis:{} rescheduledCount:{}",
            dirtyKey,
            retryCount,
            retryDelayMillis,
            rescheduledCount,
            exception);
    }

    private void rescheduleBatch(
        String token,
        List<String> dirtyKeys,
        Exception exception) {
        long retryAtMillis = System.currentTimeMillis() + RETRY_DELAY_MILLIS;
        long rescheduledCount = raffleStock.rescheduleDirtyKeys(
            token,
            dirtyKeys,
            retryAtMillis);
        log.error(
            "奖品库存系统性同步失败，已整批延迟 batchSize:{} rescheduledCount:{}",
            dirtyKeys.size(),
            rescheduledCount,
            exception);
    }

    private void rescheduleSafely(
        String token,
        List<String> dirtyKeys,
        Exception cause) {
        if (dirtyKeys.isEmpty()) return;
        try {
            rescheduleBatch(token, dirtyKeys, cause);
        } catch (Exception rescheduleException) {
            log.error("奖品库存重新调度失败，等待租约超时恢复", rescheduleException);
        }
    }

    private boolean isSystemicFailure(Throwable throwable) {
        Throwable current = throwable;
        while (null != current) {
            if (current instanceof DataAccessResourceFailureException
                || current.getClass().getName().startsWith("org.redisson.client.")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private long calculateRetryDelayMillis(long retryCount) {
        long delayMillis = RETRY_DELAY_MILLIS;
        for (long count = 1;
            count < retryCount && delayMillis < MAX_RETRY_DELAY_MILLIS;
            count++) {
            delayMillis = Math.min(delayMillis * 2, MAX_RETRY_DELAY_MILLIS);
        }
        return delayMillis;
    }

    private String buildFailureReason(Throwable throwable) {
        Throwable rootCause = throwable;
        while (null != rootCause.getCause()) {
            rootCause = rootCause.getCause();
        }
        String message = rootCause.getMessage();
        String reason = rootCause.getClass().getSimpleName()
            + (null == message ? "" : ": " + message);
        return reason.length() <= 500 ? reason : reason.substring(0, 500);
    }

    private long processingLeaseMillis() {
        return TimeUnit.SECONDS.toMillis(processingLeaseSeconds);
    }

    private void requirePositive(String propertyName, long value) {
        if (value <= 0) {
            throw new IllegalArgumentException(
                "app.config.award-stock-sync." + propertyName + " 必须大于 0");
        }
    }
}
