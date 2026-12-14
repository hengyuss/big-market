package com.hengyuss.domain.award.model.aggregate;

import com.hengyuss.domain.award.model.entity.UserAwardRecordEntity;
import com.hengyuss.domain.award.model.entity.UserCreditAwardEntity;
import com.hengyuss.domain.award.model.valobj.AwardStateVO;
import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class GiveOutPrizesAggregate {

  private String userId;
  private UserAwardRecordEntity userAwardRecord;
  private UserCreditAwardEntity userCreditAwardEntity;

  public static UserAwardRecordEntity buildDistributeUserAwardRecordEntity(String userId, String orderId, Integer awardId, AwardStateVO awardState) {
    UserAwardRecordEntity userAwardRecord = new UserAwardRecordEntity();
    userAwardRecord.setUserId(userId);
    userAwardRecord.setOrderId(orderId);
    userAwardRecord.setAwardId(awardId);
    userAwardRecord.setAwardState(awardState);
    return userAwardRecord;
  }

  public static UserCreditAwardEntity buildUserCreditAwardEntity(String userId, BigDecimal creditAmount) {
    return UserCreditAwardEntity.builder().userId(userId).creditAmount(creditAmount).build();
  }

}
