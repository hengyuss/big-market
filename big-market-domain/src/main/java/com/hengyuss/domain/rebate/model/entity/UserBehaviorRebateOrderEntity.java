package com.hengyuss.domain.rebate.model.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 用户行为返利流水订单领域实体。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class UserBehaviorRebateOrderEntity {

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

    /** 业务唯一ID */
    private String bizId;

}
