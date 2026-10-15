package com.hengyuss.infrastructure.dao;

import com.hengyuss.infrastructure.dao.po.RaffleActivityPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 抽奖活动表数据访问接口。
 */
@Mapper
public interface IRaffleActivityDao {

    RaffleActivityPO queryByPrimaryId(@Param("id") Long id);

    RaffleActivityPO queryByActivityId(@Param("activityId") Long activityId);

    /** 新增记录，返回影响行数并回填自增ID。 */
    int insert(RaffleActivityPO po);

    Long queryStrategyIdByActivityId(Long activityId);

    Long queryActivityIdByStrategyId(Long strategyId);
}
