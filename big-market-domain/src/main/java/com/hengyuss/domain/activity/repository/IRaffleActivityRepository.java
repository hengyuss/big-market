package com.hengyuss.domain.activity.repository;

import com.hengyuss.domain.activity.model.aggregate.CreateOrderAggregate;
import com.hengyuss.domain.activity.model.entity.RaffleActivityCountEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivityEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivitySkuEntity;

public interface IRaffleActivityRepository {

    RaffleActivitySkuEntity queryActivitySku(Long sku);

    RaffleActivityEntity queryRaffleActivityByActivityId(Long activityId);

    RaffleActivityCountEntity queryRaffleActivityCountByActivityCountId(Long activityCountId);

    void doSaveOrder(CreateOrderAggregate createOrderAggregate);
}
