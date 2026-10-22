package com.hengyuss.domain.credit.repository;

import com.hengyuss.domain.credit.model.aggregate.TradeAggregate;

public interface ICreditRepository {

  void saveUserCreditTradeOrder(TradeAggregate tradeAggregate);
}
