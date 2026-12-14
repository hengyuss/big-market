package com.hengyuss.infrastructure.dao.po;

import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 抽奖活动商品持久化对象，对应表 raffle_activity_sku。
 */
@Data
public class RaffleActivitySkuPO {

    /** 自增ID */
    private Long id;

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

    /** 创建时间 */
    private Date createTime;

    /** 更新时间 */
    private Date updateTime;

}
