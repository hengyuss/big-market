package com.hengyuss.domain.activity.model.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 抽奖活动账户月次数领域实体。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class RaffleActivityAccountMonthEntity {

    /** 用户ID */
    private String userId;

    /** 活动ID */
    private Long activityId;

    /** 月份（yyyy-MM） */
    private String month;

    /** 月次数 */
    private Integer monthCount;

    /** 月次数-剩余 */
    private Integer monthCountSurplus;

}
