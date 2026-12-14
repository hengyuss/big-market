package com.hengyuss.domain.activity.service;

import com.hengyuss.domain.activity.model.valobj.ActivitySkuStockTaskStatsVO;
import java.util.List;

public interface IRaffleActivitySkuStock {

    List<String> claimDirtyKeys(int maxClaimCount, String token, long deadlineTimeMillis);

    ActivitySkuStockTaskStatsVO queryTaskStats();

    void syncRedisSkuStock(List<String> dirtyKeys);

    long ackDirtyKeys(String token, List<String> dirtyKeys);

    long recoverExpiredDirtyKeys(long currentTimeMillis, int maxRecoverCount);


    long rescheduleDirtyKeys(
        String token,
        List<String> dirtyKeys,
        long retryTimeMillis);

    List<String> renewDirtyKeyLeases(
        String token,
        List<String> dirtyKeys,
        long retryTimeMillis);

    long incrementRetryCount(
        String token,
        String dirtyKey);

    long deadLetterDirtyKey(
        String token,
        String dirtyKey,
        String reason,
        long deadTimeMillis);

    long replayDeadDirtyKey(String dirtyKey);
}
