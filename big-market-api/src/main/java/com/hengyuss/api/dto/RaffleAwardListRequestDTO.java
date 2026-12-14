package com.hengyuss.api.dto;

import lombok.Data;

@Data
public class RaffleAwardListRequestDTO {
    // 抽奖策略ID
    private Long strategyId;

  // 用户ID
  private String userId;
  // 抽奖活动ID
  private Long activityId;

}
