package com.hengyuss.domain.rebate.model.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 日常行为返利配置领域实体。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class DailyBehaviorRebateEntity {

    /** 行为类型（sign 签到、openai_pay 支付） */
    private String behaviorType;

    /** 返利描述 */
    private String rebateDesc;

    /** 返利类型（sku 活动库存充值商品、integral 用户活动积分） */
    private String rebateType;

    /** 返利配置 */
    private String rebateConfig;

    /** 状态（open 开启、close 关闭） */
    private String state;

}
