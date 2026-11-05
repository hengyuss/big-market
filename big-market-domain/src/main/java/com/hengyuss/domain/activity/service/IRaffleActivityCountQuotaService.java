package com.hengyuss.domain.activity.service;

import com.hengyuss.domain.activity.model.entity.DeliveryOrderEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivityAccountEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivityShopCartEntity;
import com.hengyuss.domain.activity.model.entity.UnpaidActivityOrderEntity;

public interface IRaffleActivityCountQuotaService {

  UnpaidActivityOrderEntity createRaffleActivityOrder(RaffleActivityShopCartEntity activityShopCartEntity);


  UnpaidActivityOrderEntity createOrder(RaffleActivityShopCartEntity skuRechargeEntity);

  RaffleActivityAccountEntity queryActivityAccountEntity(Long activityId, String userId);

  Integer queryRaffleActivityAccountPartakeCount(Long activityId, String userId);

  void updateOrder(DeliveryOrderEntity deliveryOrderEntity);

  Integer queryRaffleActivityAccountDayPartakeCount(Long activityId, String userId);
}
