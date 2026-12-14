package com.hengyuss.domain.strategy.service;

import com.hengyuss.domain.strategy.model.vo.StrategyAwardStockTaskStatsVO;
import java.util.List;

public interface IRaffleStock {

    List<String> claimDirtyKeys(int claimBatchSize, String token, long deadlineTimeMillis);

    StrategyAwardStockTaskStatsVO queryTaskStats();

    void syncRedisStock(List<String> dirtyKeys);

    long ackDirtyKeys(String token, List<String> dirtyKeys);

    long recoverExpiredDirtyKeys(long currentTimeMillis, int recoverBatchSize);

    long rescheduleDirtyKeys(String token, List<String> dirtyKeys, long retryAtMillis);

    List<String> renewDirtyKeyLeases(
        String token,
        List<String> dirtyKeys,
        long newDeadlineMillis);

    long incrementRetryCount(String token, String dirtyKey);

    long deadLetterDirtyKey(
        String token,
        String dirtyKey,
        String reason,
        long deadTimeMillis);

    long replayDeadDirtyKey(String dirtyKey);
}
