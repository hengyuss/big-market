package com.hengyuss.domain.activity.service;

import com.alibaba.fastjson.JSON;
import com.hengyuss.domain.activity.model.entity.*;
import com.hengyuss.domain.activity.repository.IRaffleActivityRepository;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public abstract class AbstractRaffleActivity implements IRaffleOrder{


    protected IRaffleActivityRepository activityRepository;

    public AbstractRaffleActivity(IRaffleActivityRepository activityRepository) {
        this.activityRepository = activityRepository;
    }



    @Override
    public RaffleActivityOrderEntity createRaffleActivityOrder(RaffleActivityShopCartEntity activityShopCartEntity) {
        RaffleActivitySkuEntity activitySkuEntity = activityRepository.queryActivitySku(activityShopCartEntity.getSku());
        RaffleActivityEntity activityEntity = activityRepository.queryRaffleActivityByActivityId(activitySkuEntity.getActivityId());
        RaffleActivityCountEntity activityCountEntity = activityRepository.queryRaffleActivityCountByActivityCountId(activitySkuEntity.getActivityCountId());

        log.info("查询结果：{} {} {}", JSON.toJSONString(activitySkuEntity), JSON.toJSONString(activityEntity), JSON.toJSONString(activityCountEntity));

        return RaffleActivityOrderEntity.builder().build();

    }
}
