package com.hengyuss.domain.activity.repository;

import com.hengyuss.domain.activity.model.aggregate.CreatePartakeOrderAggregate;
import com.hengyuss.domain.activity.model.aggregate.CreateQuotaOrderAggregate;
import com.hengyuss.domain.activity.model.entity.*;
import com.hengyuss.domain.activity.model.valobj.ActivitySkuStockTaskStatsVO;
import java.util.List;

public interface IRaffleActivityRepository {

    RaffleActivitySkuEntity queryActivitySku(Long sku);

    RaffleActivityEntity queryRaffleActivityByActivityId(Long activityId);

    RaffleActivityCountEntity queryRaffleActivityCountByActivityCountId(Long activityCountId);

    void doSaveNoPayOrder(CreateQuotaOrderAggregate createQuotaOrderAggregate);

    void cacheActivitySkuStockCount(String cacheKey, Integer stockCount);

    boolean subtractionActivitySkuStock(Long activityId, Long sku, String cacheKey);

    void saveCreatePartakeOrderAggregate(CreatePartakeOrderAggregate createPartakeOrderAggregate);

    UserRaffleOrderEntity queryNoUsedRaffleOrder(PartakeRaffleActivityEntity partakeRaffleActivityEntity);

    RaffleActivityAccountEntity queryRaffleActivityAccountByUserId(String userId, Long activityId);

    RaffleActivityAccountMonthEntity queryActivityAccountMonthByUserId(String userId, Long activityId, String month);

    RaffleActivityAccountDayEntity queryActivityAccountDayByUserId(String userId, Long activityId, String day);

    List<RaffleActivitySkuEntity> queryActivitySkuListByActivityId(Long activityId);

  RaffleActivityAccountEntity queryActivityAccountEntity(Long activityId, String userId);

  Integer queryRaffleActivityAccountPartakeCount(Long activityId, String userId);

  void doSaveCreditPayOrder(CreateQuotaOrderAggregate createQuotaOrderAggregate);

  void updateOrder(DeliveryOrderEntity deliveryOrderEntity);

  UnpaidActivityOrderEntity queryUnpaidActivityOrder(RaffleActivityShopCartEntity activityShopCartEntity);

  List<SkuProductEntity> querySkuProductEntityListByActivityId(Long activityId);

  Integer queryRaffleActivityAccountDayPartakeCount(Long activityId, String userId);

  List<String> claimActivitySkuStockDirtyKeys(int maxClaimCount, String token,
                                               long deadlineTimeMillis);

  ActivitySkuStockTaskStatsVO queryActivitySkuStockTaskStats();

  void syncActivitySkuStock(List<String> dirtyKeys);

  long ackActivitySkuStockDirtyKeys(String token, List<String> dirtyKeys);

  long recoverExpiredActivitySkuStockDirtyKeys(long currentTimeMillis,
                                                int maxRecoverCount);

  long rescheduleActivitySkuStockDirtyKeys(
    String token,
    List<String> dirtyKeys,
    long retryTimeMillis);

  List<String> renewDirtyKeyLeases(
      String token,
      List<String> dirtyKeys,
      long retryTimeMillis);

  long incrementActivitySkuStockRetryCount(
      String token,
      String dirtyKey);

  long deadLetterActivitySkuStockDirtyKey(
      String token,
      String dirtyKey,
      String reason,
      long deadTimeMillis);

  long replayDeadActivitySkuStockDirtyKey(
      String dirtyKey);


}
