package com.hengyuss.domain.activity.service;

import com.alibaba.fastjson.JSON;
import com.hengyuss.domain.activity.model.aggregate.CreateOrderAggregate;
import com.hengyuss.domain.activity.model.entity.*;
import com.hengyuss.domain.activity.repository.IRaffleActivityRepository;
import com.hengyuss.domain.activity.service.rule.chain.IRaffleActivityChain;
import com.hengyuss.domain.activity.service.rule.chain.factory.RaffleActivityChainFactory;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public abstract class AbstractRaffleActivity implements IRaffleOrder{


    protected IRaffleActivityRepository activityRepository;

    protected RaffleActivityChainFactory raffleActivityChainFactory;

    public AbstractRaffleActivity(IRaffleActivityRepository activityRepository, RaffleActivityChainFactory factory) {
        this.raffleActivityChainFactory = factory;
        this.activityRepository = activityRepository;
    }



    @Override
    public RaffleActivityOrderEntity createRaffleActivityOrder(RaffleActivityShopCartEntity activityShopCartEntity) {
        RaffleActivitySkuEntity activitySkuEntity = activityRepository.queryActivitySku(activityShopCartEntity.getSku());
        RaffleActivityEntity activityEntity = activityRepository.queryRaffleActivityByActivityId(activitySkuEntity.getActivityId());
        RaffleActivityCountEntity activityCountEntity = activityRepository.queryRaffleActivityCountByActivityCountId(activitySkuEntity.getActivityCountId());
        IRaffleActivityChain chain = raffleActivityChainFactory.openChain();
        chain.execute(activitySkuEntity, activityEntity, activityCountEntity);

        CreateOrderAggregate createOrderAggregate = buildOrderAggregate(activityShopCartEntity, activitySkuEntity, activityEntity, activityCountEntity);

        doSaveOrder(createOrderAggregate);

        log.info("查询结果：{} {} {}", JSON.toJSONString(activitySkuEntity), JSON.toJSONString(activityEntity), JSON.toJSONString(activityCountEntity));

        return RaffleActivityOrderEntity.builder().build();

    }

    protected abstract void doSaveOrder(CreateOrderAggregate createOrderAggregate);

    protected abstract CreateOrderAggregate buildOrderAggregate(RaffleActivityShopCartEntity activityShopCartEntity, RaffleActivitySkuEntity activitySkuEntity, RaffleActivityEntity activityEntity, RaffleActivityCountEntity activityCountEntity);

}
