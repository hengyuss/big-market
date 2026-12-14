package com.hengyuss.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 用户积分订单持久化对象，对应分表 user_credit_order_xxx。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class UserCreditOrderPO {

    /** 自增ID */
    private Long id;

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

    /** 创建时间 */
    private Date createTime;

    /** 更新时间 */
    private Date updateTime;

}
