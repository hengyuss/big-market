package com.hengyuss.trigger.job;

import com.hengyuss.domain.activity.service.IRaffleActivitySkuStock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

@Slf4j
@Component()
public class UpdateActivitySkuStockJob {
    @Resource
    private IRaffleActivitySkuStock skuStock;

    private static final int MAX_CONSUME_NUM = 1000;
    private static final int MAX_RECOVER_NUM = 1000;
    private static final long PROCESSING_LEASE_MILLIS = TimeUnit.SECONDS.toMillis(30);

    @Scheduled(cron = "0/1 * * * * ?")
    public void exec() {
        try {
            long currentTimeMillis = System.currentTimeMillis();
            long recoveredCount = skuStock.recoverExpiredDirtyKeys(currentTimeMillis,
                MAX_RECOVER_NUM);
            if (recoveredCount > 0) {
                log.warn("定时任务，恢复超时的活动 SKU 库存脏状态 recoveredCount:{}", recoveredCount);
            }

            String token = UUID.randomUUID().toString();
            List<String> dirtyKeys = skuStock.claimDirtyKeys(MAX_CONSUME_NUM, token,
                currentTimeMillis + PROCESSING_LEASE_MILLIS);
            if (dirtyKeys.isEmpty()) return;

            skuStock.syncRedisSkuStock(dirtyKeys);
            long ackedCount = skuStock.ackDirtyKeys(token, dirtyKeys);
            log.info("定时任务，批量同步活动 SKU 库存 claimedCount:{} ackedCount:{}",
                dirtyKeys.size(), ackedCount);
        } catch (Exception e) {
            log.error("定时任务，更新活动sku库存失败", e);
        }
    }

}
