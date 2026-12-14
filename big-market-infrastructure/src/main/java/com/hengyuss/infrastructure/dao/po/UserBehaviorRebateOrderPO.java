package com.hengyuss.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 用户行为返利流水订单持久化对象，对应分表 user_behavior_rebate_order_xxx。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class UserBehaviorRebateOrderPO {

    /** 自增ID */
    private Long id;

    /** 用户ID */
    private String userId;

    /** 订单ID */
    private String orderId;

    /** 行为类型（sign 签到、openai_pay 支付） */
    private String behaviorType;

    /** 返利描述 */
    private String rebateDesc;

    /** 返利类型（sku 活动库存充值商品、integral 用户活动积分） */
    private String rebateType;

    /** 返利配置（sku值、积分值） */
    private String rebateConfig;

    private String outBusinessNo;

    /** 业务唯一ID */
    private String bizId;

    /** 创建时间 */
    private Date createTime;

    /** 更新时间 */
    private Date updateTime;

}
