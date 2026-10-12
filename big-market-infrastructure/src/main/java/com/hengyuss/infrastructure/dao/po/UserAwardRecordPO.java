package com.hengyuss.infrastructure.dao.po;

import lombok.Data;

import java.util.Date;

/**
 * 用户中奖记录持久化对象，对应分表 user_award_record_xxx。
 */
@Data
public class UserAwardRecordPO {

    /** 自增ID */
    private Long id;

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
    private String awardState;

    /** 创建时间 */
    private Date createTime;

    /** 更新时间 */
    private Date updateTime;

}
