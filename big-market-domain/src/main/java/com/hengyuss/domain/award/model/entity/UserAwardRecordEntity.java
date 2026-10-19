package com.hengyuss.domain.award.model.entity;

import com.hengyuss.domain.award.model.valobj.AwardStateVO;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 用户中奖记录领域实体。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class UserAwardRecordEntity {

    /** 用户ID */
    private String userId;

    /** 活动ID */
    private Long activityId;

    /** 抽奖策略ID */
    private Long strategyId;

    /** 抽奖订单ID，作为幂等键 */
    private String orderId;

    /** 奖品ID */
    private Integer awardId;

    /** 奖品标题 */
    private String awardTitle;

    /** 中奖时间 */
    private Date awardTime;

    /** 奖品状态：create、completed */
    private AwardStateVO awardState;

    private String awardConfig;

}
