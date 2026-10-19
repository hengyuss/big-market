package com.hengyuss.domain.award.model.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class DistributeAwardEntity {

  private String userId;
  private String orderId;
  private Integer awardId;
  private String awardConfig;

}
