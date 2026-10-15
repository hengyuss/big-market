package com.hengyuss.domain.rebate.repository;

import com.hengyuss.domain.rebate.model.aggregate.BehaviorRebateAggregate;
import com.hengyuss.domain.rebate.model.valobj.BehaviorTypeVO;
import com.hengyuss.domain.rebate.model.valobj.DailyBehaviorRebateVO;
import java.util.List;

public interface IBehaviorRebateRepository {

  void saveUserRebateRecord(String userId, List<BehaviorRebateAggregate> behaviorRebateAggregates);

  List<DailyBehaviorRebateVO> queryDailyBehaviorRebateConfig(BehaviorTypeVO behaviorTypeVO);
}
