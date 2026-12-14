package com.hengyuss.infrastructure.dao.po;

import lombok.Data;

import java.util.Date;

/**
 * 抽奖策略持久化对象，对应表 strategy。
 */
@Data
public class StrategyPO {

    /** 自增ID */
    private Long id;

    /** 抽奖策略ID */
    private Long strategyId;

    /** 抽奖策略描述 */
    private String strategyDesc;

    private String ruleModels;
    /** 创建时间 */
    private Date createTime;

    /** 更新时间 */
    private Date updateTime;

}
