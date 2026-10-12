package com.hengyuss.domain.activity.service.quota.rule.chain.impl;

import com.hengyuss.domain.activity.model.entity.RaffleActivityCountEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivityEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivitySkuEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component("raffle_activity_stock_verify")
public class ActivityStockVerifyChain extends AbstractRaffleActivityChain{


    @Override
    public boolean execute(RaffleActivitySkuEntity skuEntity, RaffleActivityEntity activityEntity, RaffleActivityCountEntity activityCountEntity) {
        return next().execute(skuEntity, activityEntity, activityCountEntity);
    }
}
