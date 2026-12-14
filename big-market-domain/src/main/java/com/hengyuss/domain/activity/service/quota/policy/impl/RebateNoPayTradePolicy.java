package com.hengyuss.domain.activity.service.quota.policy.impl;

import com.hengyuss.domain.activity.model.aggregate.CreateQuotaOrderAggregate;
import com.hengyuss.domain.activity.model.valobj.OrderStateVO;
import com.hengyuss.domain.activity.repository.IRaffleActivityRepository;
import com.hengyuss.domain.activity.service.quota.policy.ITradePolicy;
import java.math.BigDecimal;
import javax.annotation.Resource;
import org.springframework.stereotype.Service;

@Service("rebate_no_pay_trade")
public class RebateNoPayTradePolicy implements ITradePolicy {

  @Resource
  private  IRaffleActivityRepository  raffleActivityRepository;

  @Override
  public void trade(CreateQuotaOrderAggregate createQuotaOrderAggregate) {
    createQuotaOrderAggregate.setOrderState(OrderStateVO.completed);
    createQuotaOrderAggregate.getActivityOrderEntity().setPayAmount(BigDecimal.ZERO);
    raffleActivityRepository.doSaveNoPayOrder(createQuotaOrderAggregate);
  }
}
