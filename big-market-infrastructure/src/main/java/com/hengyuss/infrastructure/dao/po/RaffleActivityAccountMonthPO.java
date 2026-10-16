package com.hengyuss.infrastructure.dao.po;

import java.text.SimpleDateFormat;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 抽奖活动账户月次数持久化对象，对应表 raffle_activity_account_month。
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class RaffleActivityAccountMonthPO {

  private final SimpleDateFormat dateFormatMonth = new SimpleDateFormat("yyyy-MM");
    /** 自增ID */
    private Long id;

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

    /** 创建时间 */
    private Date createTime;

    /** 更新时间 */
    private Date updateTime;

  public String currentMonth() {
    return dateFormatMonth.format(new Date());
  }
}
