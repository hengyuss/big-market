package com.hengyuss.trigger.job;

import cn.bugstack.middleware.db.router.strategy.IDBRouterStrategy;
import com.hengyuss.domain.task.model.entity.TaskEntity;
import com.hengyuss.domain.task.service.ITaskService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;

@Slf4j
@Component()
@ConditionalOnProperty(
    prefix = "app.config",
    name = "scheduled-jobs-enabled",
    havingValue = "true",
    matchIfMissing = true
)
public class SendMessageTaskJob {

    @Resource
    private ITaskService taskService;
    @Resource
    private ThreadPoolExecutor executor;
    @Resource
    private IDBRouterStrategy dbRouter;

    /**
     * 单实例内的分片扫描护栏。
     *
     * <p>数据库租约和 CAS 负责多实例间的业务正确性；这个本地集合只负责避免同一实例
     * 每 5 秒重复提交尚未结束的分片扫描，防止数据库故障期间线程池队列持续积压。</p>
     */
    private final Set<Integer> runningShards = ConcurrentHashMap.newKeySet();

    @Scheduled(cron = "0/5 * * * * ?")
    public void exec() {
        try {
            // 获取分库数量
            int dbCount = dbRouter.dbCount();

            // 逐个库扫描表【每个库一个任务表】
            for (int dbIdx = 1; dbIdx <= dbCount; dbIdx++) {
                int finalDbIdx = dbIdx;

                if (!runningShards.add(finalDbIdx)) {
                    log.warn(
                        "MQ任务分片上一轮扫描尚未结束，本轮跳过 dbIdx:{}",
                        finalDbIdx);
                    continue;
                }

                try {
                    executor.execute(() -> {
                        try {
                            scanShard(finalDbIdx);
                        } finally {
                            runningShards.remove(finalDbIdx);
                        }
                    });
                } catch (RuntimeException submitException) {
                    // 提交失败时任务不会执行，必须主动释放护栏，否则该分片将永久跳过。
                    runningShards.remove(finalDbIdx);
                    log.error(
                        "MQ任务分片扫描提交线程池失败 dbIdx:{}",
                        finalDbIdx,
                        submitException);
                }
            }
        } catch (Exception e) {
            log.error("定时任务，扫描MQ任务表发送消息失败。", e);
        } finally {
            dbRouter.clear();
        }
    }

    private void scanShard(int dbIdx) {
        List<TaskEntity> taskEntities;

        try {
            dbRouter.setDBKey(dbIdx);
            dbRouter.setTBKey(0);

            int deadCount = taskService.markExpiredExhaustedTasksDead();
            if (deadCount > 0) {
                log.warn(
                    "MQ任务租约过期且重试次数耗尽，已转入dead dbIdx:{} count:{}",
                    dbIdx,
                    deadCount);
            }

            taskEntities = taskService.queryNoSendMessageTaskList();
        } catch (Exception e) {
            log.error("定时任务扫描MQ任务分库失败 dbIdx:{}", dbIdx, e);
            return;
        } finally {
            // 扫描依赖手工分库路由；单条任务处理改由 userId 自动路由。
            dbRouter.clear();
        }

        for (TaskEntity taskEntity : taskEntities) {
            try {
                taskService.processTask(taskEntity);
            } catch (Exception e) {
                // 单条任务异常不能中断同一批次的其他任务。
                log.error(
                    "定时任务处理MQ任务异常 dbIdx:{} taskId:{} messageId:{} userId:{} topic:{}",
                    dbIdx,
                    taskEntity.getId(),
                    taskEntity.getMessageId(),
                    taskEntity.getUserId(),
                    taskEntity.getTopic(),
                    e);
            }
        }
    }

}
