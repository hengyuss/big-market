package com.hengyuss.infrastructure.dao;

import cn.bugstack.middleware.db.router.annotation.DBRouterStrategy;
import com.hengyuss.infrastructure.dao.po.RaffleActivityAccountFlowPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 抽奖活动账户流水表数据访问接口。
 */
@Mapper
@DBRouterStrategy(splitTable = true)
public interface IRaffleActivityAccountFlowDao {

    RaffleActivityAccountFlowPO queryByPrimaryId(@Param("id") Long id);

    RaffleActivityAccountFlowPO queryByFlowId(@Param("flowId") String flowId);

    RaffleActivityAccountFlowPO queryByBizId(@Param("bizId") String bizId);

    /** 新增记录，返回影响行数并回填自增ID。 */
    int insert(RaffleActivityAccountFlowPO po);

}
