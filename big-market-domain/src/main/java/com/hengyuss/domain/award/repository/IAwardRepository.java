package com.hengyuss.domain.award.repository;

import com.hengyuss.domain.award.model.aggregate.GiveOutPrizesAggregate;
import com.hengyuss.domain.award.model.aggregate.UserAwardRecordAggregate;
import java.util.List;

public interface IAwardRepository {

    void saveUserAwardRecord(UserAwardRecordAggregate userAwardRecordAggregate);

  String queryAwardConfig(Integer awardId);

  void saveGiveOutPrizesAggregate(GiveOutPrizesAggregate giveOutPrizesAggregate);

  void saveGiveOutPrizesAggregateBatch(
      List<GiveOutPrizesAggregate> giveOutPrizesAggregates);

  String queryAwardKey(Integer awardId);
}
