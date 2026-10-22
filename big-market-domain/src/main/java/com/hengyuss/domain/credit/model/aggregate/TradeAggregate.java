package com.hengyuss.domain.credit.model.aggregate;

import com.hengyuss.domain.credit.model.entity.CreditAccountEntity;
import com.hengyuss.domain.credit.model.entity.CreditOrderEntity;
import com.hengyuss.domain.credit.model.valobj.TradeNameVO;
import com.hengyuss.domain.credit.model.valobj.TradeTypeVO;
import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.apache.commons.lang3.RandomStringUtils;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class TradeAggregate {

  private String userId;
  private CreditAccountEntity creditAccountEntity;
  private CreditOrderEntity creditOrderEntity;

  public static CreditAccountEntity createCreditAccountEntity(String userId, BigDecimal adjustAmount) {
    return CreditAccountEntity.builder().userId(userId).adjustAmount(adjustAmount).build();
  }

  public static CreditOrderEntity createCreditOrderEntity(String userId, TradeNameVO tradeNameVO, TradeTypeVO tradeTypeVO, BigDecimal tradeAmount, String outBusinessNo) {
    return CreditOrderEntity.builder()
        .userId(userId)
        .orderId(RandomStringUtils.randomNumeric(12))
        .tradeName(tradeNameVO)
        .tradeType(tradeTypeVO)
        .tradeAmount(tradeAmount)
        .outBusinessNo(outBusinessNo).build();
  }


}
