package com.hengyuss.domain.activity.model.entity;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class UnpaidActivityOrderEntity {

  private String userId;

  private String orderId;

  private String outBusinessNo;

  private BigDecimal payAmount;

}
