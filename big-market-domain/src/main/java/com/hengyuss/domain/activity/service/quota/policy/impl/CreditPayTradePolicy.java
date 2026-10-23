package com.hengyuss.domain.activity.service.quota.policy.impl;

import com.hengyuss.domain.activity.model.aggregate.CreateQuotaOrderAggregate;
import com.hengyuss.domain.activity.model.valobj.OrderStateVO;
import com.hengyuss.domain.activity.repository.IRaffleActivityRepository;
import com.hengyuss.domain.activity.service.quota.policy.ITradePolicy;
import javax.annotation.Resource;
import org.springframework.stereotype.Service;

@Service("credit_pay_trade")
public class CreditPayTradePolicy implements ITradePolicy {

  @Resource
  private IRaffleActivityRepository raffleActivityRepository;

  @Override
  public void trade(CreateQuotaOrderAggregate createQuotaOrderAggregate) {
    createQuotaOrderAggregate.setOrderState(OrderStateVO.wait_pay);
    raffleActivityRepository.doSaveCreditPayOrder(createQuotaOrderAggregate);
  }
}
