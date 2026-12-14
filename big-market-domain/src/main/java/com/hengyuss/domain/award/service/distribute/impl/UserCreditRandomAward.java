package com.hengyuss.domain.award.service.distribute.impl;

import com.hengyuss.domain.award.model.aggregate.GiveOutPrizesAggregate;
import com.hengyuss.domain.award.model.entity.DistributeAwardEntity;
import com.hengyuss.domain.award.model.entity.UserAwardRecordEntity;
import com.hengyuss.domain.award.model.entity.UserCreditAwardEntity;
import com.hengyuss.domain.award.model.valobj.AwardStateVO;
import com.hengyuss.domain.award.repository.IAwardRepository;
import com.hengyuss.domain.award.service.distribute.IDistributeAward;
import com.hengyuss.types.common.Constants;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Resource;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

@Component("user_credit_random")
public class UserCreditRandomAward implements IDistributeAward {


  @Resource
  private IAwardRepository awardRepository;

  @Override
  public void giveOutPrizes(DistributeAwardEntity distributeAwardEntity) {
    awardRepository.saveGiveOutPrizesAggregate(
        buildGiveOutPrizesAggregate(distributeAwardEntity));
  }

  @Override
  public void giveOutPrizesBatch(
      List<DistributeAwardEntity> distributeAwardEntities) {
    List<GiveOutPrizesAggregate> giveOutPrizesAggregates =
        new ArrayList<>(distributeAwardEntities.size());
    for (DistributeAwardEntity distributeAwardEntity : distributeAwardEntities) {
      giveOutPrizesAggregates.add(
          buildGiveOutPrizesAggregate(distributeAwardEntity));
    }
    awardRepository.saveGiveOutPrizesAggregateBatch(giveOutPrizesAggregates);
  }

  private GiveOutPrizesAggregate buildGiveOutPrizesAggregate(
      DistributeAwardEntity distributeAwardEntity) {
    Integer awardId = distributeAwardEntity.getAwardId();
    String awardConfig = distributeAwardEntity.getAwardConfig();

    if(StringUtils.isBlank(awardConfig)){
      awardConfig = awardRepository.queryAwardConfig(awardId);
    }

    String[] creditRange = awardConfig.split(Constants.SPLIT);
    if (creditRange.length !=  2){
      throw new RuntimeException("award_config [" + awardConfig + "] 不是一个配置值， 如 1,100");
    }

    BigDecimal creditAmount = generateBigDecimal(new BigDecimal(creditRange[0]),
        new BigDecimal(creditRange[1]));

    UserAwardRecordEntity userAwardRecordEntity = GiveOutPrizesAggregate.buildDistributeUserAwardRecordEntity(
        distributeAwardEntity.getUserId(),
        distributeAwardEntity.getOrderId(), distributeAwardEntity.getAwardId(),
        AwardStateVO.complete);

    UserCreditAwardEntity userCreditAwardEntity = GiveOutPrizesAggregate.buildUserCreditAwardEntity(
        distributeAwardEntity.getUserId(), creditAmount);

    GiveOutPrizesAggregate giveOutPrizesAggregate = new GiveOutPrizesAggregate();
    giveOutPrizesAggregate.setUserId(distributeAwardEntity.getUserId());
    giveOutPrizesAggregate.setUserCreditAwardEntity(userCreditAwardEntity);
    giveOutPrizesAggregate.setUserAwardRecord(userAwardRecordEntity);
    return giveOutPrizesAggregate;
  }


  private BigDecimal generateBigDecimal(BigDecimal min, BigDecimal max) {
    if (min.equals(max)) return min;
    BigDecimal randomBigdecimal = min.add(BigDecimal.valueOf(Math.random()).multiply(max.subtract(min)));
    return randomBigdecimal.round(new MathContext(3));
  }
}
