package com.hengyuss.domain.activity.service.quota;

import com.alibaba.fastjson.JSON;
import com.hengyuss.domain.activity.model.aggregate.CreateQuotaOrderAggregate;
import com.hengyuss.domain.activity.model.entity.*;
import com.hengyuss.domain.activity.repository.IRaffleActivityRepository;
import com.hengyuss.domain.activity.service.IRaffleActivityCountQuotaService;
import com.hengyuss.domain.activity.service.quota.policy.ITradePolicy;
import com.hengyuss.domain.activity.service.quota.rule.chain.IRaffleActivityChain;
import com.hengyuss.domain.activity.service.quota.rule.chain.factory.RaffleActivityChainFactory;
import com.hengyuss.types.enums.ResponseCode;
import com.hengyuss.types.exception.AppException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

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
    public UnpaidActivityOrderEntity createRaffleActivityOrder(RaffleActivityShopCartEntity activityShopCartEntity) {

      String userId = activityShopCartEntity.getUserId();
      Long sku = activityShopCartEntity.getSku();
      String outBusinessNo = activityShopCartEntity.getOutBusinessNo();
      if (null == sku || StringUtils.isBlank(userId) || StringUtils.isBlank(outBusinessNo)) {
        throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), ResponseCode.ILLEGAL_PARAMETER.getInfo());
      }

      // 2. 查询未支付订单「一个月以内的未支付订单」
      UnpaidActivityOrderEntity unpaidCreditOrder =  activityRepository.queryUnpaidActivityOrder(activityShopCartEntity);
      if (null != unpaidCreditOrder) return unpaidCreditOrder;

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

      RaffleActivityOrderEntity activityOrderEntity = createQuotaOrderAggregate.getActivityOrderEntity();

      return UnpaidActivityOrderEntity.builder()
          .userId(userId)
          .orderId(activityOrderEntity.getOrderId())
          .outBusinessNo(activityOrderEntity.getOutBusinessNo())
          .payAmount(activityOrderEntity.getPayAmount())
          .build();
    }

  @Override
  public UnpaidActivityOrderEntity createOrder(RaffleActivityShopCartEntity skuRechargeEntity) {
      return this.createRaffleActivityOrder(skuRechargeEntity);
  }


    protected abstract CreateQuotaOrderAggregate buildOrderAggregate(RaffleActivityShopCartEntity activityShopCartEntity, RaffleActivitySkuEntity activitySkuEntity, RaffleActivityEntity activityEntity, RaffleActivityCountEntity activityCountEntity);

}
