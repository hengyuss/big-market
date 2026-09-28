package com.hengyuss.domain.activity.service.rule.chain.impl;

import com.hengyuss.domain.activity.model.entity.RaffleActivityCountEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivityEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivitySkuEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class ActivityStockVerifyChain extends AbstractRaffleActivityChain{


    @Override
    public void execute(RaffleActivitySkuEntity skuEntity, RaffleActivityEntity activityEntity, RaffleActivityCountEntity activityCountEntity) {

    }
}
