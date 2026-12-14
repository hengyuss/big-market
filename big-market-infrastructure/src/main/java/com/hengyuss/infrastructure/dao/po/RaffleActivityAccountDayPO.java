package com.hengyuss.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * 抽奖活动账户日次数持久化对象，对应表 raffle_activity_account_day。
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class RaffleActivityAccountDayPO {

    private final SimpleDateFormat dateFormatDay = new SimpleDateFormat("yy-MM-dd");

    /**
     * 自增ID
     */
    private Long id;

    /**
     * 用户ID
     */
    private String userId;

    /**
     * 活动ID
     */
    private Long activityId;

    /**
     * 日期（yyyy-MM-dd）
     */
    private String day;

    /**
     * 日次数
     */
    private Integer dayCount;

    /**
     * 日次数-剩余
     */
    private Integer dayCountSurplus;

    /**
     * 创建时间
     */
    private Date createTime;

    /**
     * 更新时间
     */
    private Date updateTime;

    public String currentDay() {
        return dateFormatDay.format(new Date());
    }
}
