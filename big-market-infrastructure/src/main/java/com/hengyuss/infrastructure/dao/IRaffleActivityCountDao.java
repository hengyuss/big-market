package com.hengyuss.infrastructure.dao;

import com.hengyuss.infrastructure.dao.po.RaffleActivityCountPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 抽奖活动次数配置表数据访问接口。
 */
@Mapper
public interface IRaffleActivityCountDao {

    RaffleActivityCountPO queryByPrimaryId(@Param("id") Long id);

    RaffleActivityCountPO queryByActivityCountId(@Param("activityCountId") Long activityCountId);

    /** 新增记录，返回影响行数并回填自增ID。 */
    int insert(RaffleActivityCountPO po);

  RaffleActivityCountPO queryRaffleActivityCountByActivityCountId(Long activityCountId);
}
