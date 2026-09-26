package com.hengyuss.infrastructure.dao.po;

import lombok.Data;

import java.util.Date;

/**
 * 抽奖活动单持久化对象，对应表 raffle_activity_order。
 */
@Data
public class RaffleActivityOrderPO {

    /** 自增ID */
    private Long id;

    /** 用户ID */
    private String userId;

    /** 活动ID */
    private Long activityId;

    /** 活动名称 */
    private String activityName;

    /** 抽奖策略ID */
    private Long strategyId;

    /** 订单ID */
    private String orderId;

    /** 下单时间 */
    private Date orderTime;

    /** 订单状态（not_used、used、expire） */
    private String state;

    /** 创建时间 */
    private Date createTime;

    /** 更新时间 */
    private Date updateTime;

}
