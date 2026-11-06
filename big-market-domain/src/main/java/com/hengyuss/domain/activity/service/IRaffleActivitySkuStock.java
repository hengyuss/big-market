package com.hengyuss.domain.activity.service;

import java.util.List;

public interface IRaffleActivitySkuStock {

    List<String> claimDirtyKeys(int maxClaimCount, String token, long deadlineTimeMillis);

    void syncRedisSkuStock(List<String> dirtyKeys);

    long ackDirtyKeys(String token, List<String> dirtyKeys);

    long recoverExpiredDirtyKeys(long currentTimeMillis, int maxRecoverCount);
}
