package com.hengyuss.domain.activity.service.quota;

import com.alibaba.fastjson.JSON;
import com.hengyuss.domain.activity.model.aggregate.CreateQuotaOrderAggregate;
import com.hengyuss.domain.activity.model.entity.*;
import com.hengyuss.domain.activity.repository.IRaffleActivityRepository;
import com.hengyuss.domain.activity.service.IRaffleActivityCountQuotaService;
import com.hengyuss.domain.activity.service.quota.policy.ITradePolicy;
import com.hengyuss.domain.activity.service.quota.rule.chain.IRaffleActivityChain;
import com.hengyuss.domain.activity.service.quota.rule.chain.factory.RaffleActivityChainFactory;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public abstract class AbstractRaffleActivityCountQuota implements IRaffleActivityCountQuotaService {


    protected IRaffleActivityRepository activityRepository;

    protected RaffleActivityChainFactory raffleActivityChainFactory;

    @Resource
    private Map<String, ITradePolicy> tradePolicyMap;

    public AbstractRaffleActivityCountQuota(IRaffleActivityRepository activityRepository, RaffleActivityChainFactory factory) {
        this.raffleActivityChainFactory = factory;
        this.activityRepository = activityRepository;
    }



    @Override
    public String createRaffleActivityOrder(RaffleActivityShopCartEntity activityShopCartEntity) {
        RaffleActivitySkuEntity activitySkuEntity = activityRepository.queryActivitySku(activityShopCartEntity.getSku());
        RaffleActivityEntity activityEntity = activityRepository.queryRaffleActivityByActivityId(activitySkuEntity.getActivityId());
        RaffleActivityCountEntity activityCountEntity = activityRepository.queryRaffleActivityCountByActivityCountId(activitySkuEntity.getActivityCountId());
        IRaffleActivityChain chain = raffleActivityChainFactory.openChain();
        chain.execute(activitySkuEntity, activityEntity, activityCountEntity);

        CreateQuotaOrderAggregate createQuotaOrderAggregate = buildOrderAggregate(activityShopCartEntity, activitySkuEntity, activityEntity, activityCountEntity);

      ITradePolicy tradePolicy = tradePolicyMap.get(
          activityShopCartEntity.getOrderTradeType().getCode());
        tradePolicy.trade(createQuotaOrderAggregate);

      log.info("查询结果：{} {} {}", JSON.toJSONString(activitySkuEntity), JSON.toJSONString(activityEntity), JSON.toJSONString(activityCountEntity));

        return createQuotaOrderAggregate.getActivityOrderEntity().getOrderId();

    }

  @Override
  public String createOrder(RaffleActivityShopCartEntity skuRechargeEntity) {
      return this.createRaffleActivityOrder(skuRechargeEntity);
  }


    protected abstract CreateQuotaOrderAggregate buildOrderAggregate(RaffleActivityShopCartEntity activityShopCartEntity, RaffleActivitySkuEntity activitySkuEntity, RaffleActivityEntity activityEntity, RaffleActivityCountEntity activityCountEntity);

}
