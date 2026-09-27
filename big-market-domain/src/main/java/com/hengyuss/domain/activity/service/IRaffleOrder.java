package com.hengyuss.domain.activity.service;

import com.hengyuss.domain.activity.model.entity.RaffleActivityOrderEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivityShopCartEntity;

public interface IRaffleOrder {

    RaffleActivityOrderEntity createRaffleActivityOrder(RaffleActivityShopCartEntity activityShopCartEntity);


}
