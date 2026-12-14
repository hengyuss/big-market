package com.hengyuss.domain.activity.model.entity;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 抽奖活动商品领域实体。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class RaffleActivitySkuEntity {

    /** 商品sku */
    private Long sku;

    /** 活动ID */
    private Long activityId;

    /** 活动个人参与次数ID */
    private Long activityCountId;

    /** 商品库存 */
    private Integer stockCount;

    /** 剩余库存 */
    private Integer stockCountSurplus;

    /** 商品金额【积分】 */
    private BigDecimal productAmount;

}
