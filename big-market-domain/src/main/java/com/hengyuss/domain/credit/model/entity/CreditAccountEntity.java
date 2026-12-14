package com.hengyuss.domain.credit.model.entity;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class CreditAccountEntity {

  private String userId;

  private BigDecimal adjustAmount;

}
