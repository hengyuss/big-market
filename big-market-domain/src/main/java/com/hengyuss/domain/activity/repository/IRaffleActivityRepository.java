package com.hengyuss.domain.activity.repository;

import com.hengyuss.domain.activity.model.aggregate.CreateOrderAggregate;
import com.hengyuss.domain.activity.model.entity.RaffleActivityCountEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivityEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivitySkuEntity;
import com.hengyuss.domain.activity.model.valobj.ActivitySkuStockKeyVO;

import java.util.Date;

public interface IRaffleActivityRepository {

    RaffleActivitySkuEntity queryActivitySku(Long sku);

    RaffleActivityEntity queryRaffleActivityByActivityId(Long activityId);

    RaffleActivityCountEntity queryRaffleActivityCountByActivityCountId(Long activityCountId);

    void doSaveOrder(CreateOrderAggregate createOrderAggregate);

    void cacheActivitySkuStockCount(String cacheKey, Integer stockCount);

    boolean subtractionActivitySkuStock(Long sku, String cacheKey, Date endDateTime);

    void activitySkuStockConsumeSendQueue(ActivitySkuStockKeyVO build);

    ActivitySkuStockKeyVO takeQueueValue();

    void clearQueueValue();

    void updateActivitySkuStock(Long sku);

    void clearActivitySkuStock(Long sku);
}
