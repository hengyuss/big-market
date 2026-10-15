package com.hengyuss.domain.rebate.service;

import com.hengyuss.domain.rebate.model.entity.BehaviorEntity;
import java.util.List;

public interface IBehaviorRebateService {

  List<String> createOrder(BehaviorEntity behaviorEntity);

}
