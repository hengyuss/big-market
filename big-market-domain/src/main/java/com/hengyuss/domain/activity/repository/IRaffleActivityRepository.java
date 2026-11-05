package com.hengyuss.domain.activity.repository;

import com.hengyuss.domain.activity.model.aggregate.CreatePartakeOrderAggregate;
import com.hengyuss.domain.activity.model.aggregate.CreateQuotaOrderAggregate;
import com.hengyuss.domain.activity.model.entity.*;
import com.hengyuss.domain.activity.model.valobj.ActivitySkuStockKeyVO;

import java.util.Date;
import java.util.List;

public interface IRaffleActivityRepository {

    RaffleActivitySkuEntity queryActivitySku(Long sku);

    RaffleActivityEntity queryRaffleActivityByActivityId(Long activityId);

    RaffleActivityCountEntity queryRaffleActivityCountByActivityCountId(Long activityCountId);

    void doSaveNoPayOrder(CreateQuotaOrderAggregate createQuotaOrderAggregate);

    void cacheActivitySkuStockCount(String cacheKey, Integer stockCount);

    boolean subtractionActivitySkuStock(Long sku, String cacheKey, Date endDateTime);

    void activitySkuStockConsumeSendQueue(ActivitySkuStockKeyVO build);

    ActivitySkuStockKeyVO takeQueueValue();

    void clearQueueValue();

    void updateActivitySkuStock(Long sku);

    void clearActivitySkuStock(Long sku);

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
}
