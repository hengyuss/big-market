package com.hengyuss.domain.award.model.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * 用户积分订单领域实体。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class UserCreditOrderEntity {

    /** 用户ID */
    private String userId;

    /** 订单ID */
    private String orderId;

    /** 交易名称 */
    private String tradeName;

    /** 交易类型：forward-正向、reverse-逆向 */
    private String tradeType;

    /** 交易金额 */
    private BigDecimal tradeAmount;

    /** 业务防重ID，由外部业务透传 */
    private String outBusinessNo;

}
