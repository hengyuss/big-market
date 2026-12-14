package com.hengyuss.domain.activity.model.valobj;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 库存回写两阶段任务协议的状态快照。
 */
@Getter
@AllArgsConstructor
public class ActivitySkuStockTaskStatsVO {

    private final long readyCount;
    private final long processingOwnerCount;
    private final long processingDeadlineCount;
    private final long retryCount;
    private final long deadCount;

    public boolean isEmpty() {
        return readyCount == 0
            && processingOwnerCount == 0
            && processingDeadlineCount == 0
            && retryCount == 0
            && deadCount == 0;
    }

    public boolean hasLeaseMismatch() {
        return processingOwnerCount != processingDeadlineCount;
    }
}
