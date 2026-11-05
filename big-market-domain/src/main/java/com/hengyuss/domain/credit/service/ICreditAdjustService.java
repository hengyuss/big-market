package com.hengyuss.domain.credit.service;

import com.hengyuss.domain.credit.model.entity.CreditAccountEntity;
import com.hengyuss.domain.credit.model.entity.TradeEntity;

public interface ICreditAdjustService {

  String createOrder(TradeEntity tradeEntity);

  CreditAccountEntity queryUserCreditAccount(String userId);
}
