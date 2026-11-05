package com.hengyuss.domain.activity.model.entity;

import com.hengyuss.domain.activity.model.valobj.OrderStateVO;
import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 抽奖活动单领域实体。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class RaffleActivityOrderEntity {

    /** 用户ID */
    private String userId;

    /** 商品sku */
    private Long sku;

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

    /** 总次数 */
    private Integer totalCount;

    /** 日次数 */
    private Integer dayCount;

    /** 月次数 */
    private Integer monthCount;

    /** 订单状态 */
    private OrderStateVO state;

    /** 支付金额【积分】 */
    private BigDecimal payAmount;

    /** 业务防重ID，由外部系统透传 */
    private String outBusinessNo;

}
