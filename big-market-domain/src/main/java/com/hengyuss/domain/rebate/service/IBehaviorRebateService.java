package com.hengyuss.domain.rebate.service;

import com.hengyuss.domain.rebate.model.entity.BehaviorEntity;
import com.hengyuss.domain.rebate.model.entity.BehaviorRebateOrderEntity;
import java.util.List;

public interface IBehaviorRebateService {

  List<String> createOrder(BehaviorEntity behaviorEntity);

  List<BehaviorRebateOrderEntity> queryOrderByOutBusinessNo(String userId, String outBusinessNo);

}
