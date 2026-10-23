package com.hengyuss.domain.activity.service;

import com.hengyuss.domain.activity.model.entity.DeliveryOrderEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivityAccountEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivityShopCartEntity;

public interface IRaffleActivityCountQuotaService {

  String createRaffleActivityOrder(RaffleActivityShopCartEntity activityShopCartEntity);


  String createOrder(RaffleActivityShopCartEntity skuRechargeEntity);

  RaffleActivityAccountEntity queryActivityAccountEntity(Long activityId, String userId);

  Integer queryRaffleActivityAccountPartakeCount(Long activityId, String userId);

  void updateOrder(DeliveryOrderEntity deliveryOrderEntity);
}
