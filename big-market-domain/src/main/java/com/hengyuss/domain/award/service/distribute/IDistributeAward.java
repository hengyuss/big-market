package com.hengyuss.domain.award.service.distribute;

import com.hengyuss.domain.award.model.entity.DistributeAwardEntity;
import java.util.List;

public interface IDistributeAward {

  void giveOutPrizes(DistributeAwardEntity distributeAwardEntity);

  /** 不支持共享事务的奖品类型默认保持原来的逐条发放语义。 */
  default void giveOutPrizesBatch(
      List<DistributeAwardEntity> distributeAwardEntities) {
    for (DistributeAwardEntity distributeAwardEntity : distributeAwardEntities) {
      giveOutPrizes(distributeAwardEntity);
    }
  }

}
