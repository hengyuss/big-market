package com.hengyuss.domain.activity.service.quota.policy;

import com.hengyuss.domain.activity.model.aggregate.CreateQuotaOrderAggregate;

public interface ITradePolicy {


  void trade(CreateQuotaOrderAggregate  createQuotaOrderAggregate);

}
