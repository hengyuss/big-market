package com.hengyuss.infrastructure.dao;

import cn.bugstack.middleware.db.router.annotation.DBRouter;
import cn.bugstack.middleware.db.router.annotation.DBRouterStrategy;
import com.hengyuss.infrastructure.dao.po.RaffleActivityAccountPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 抽奖活动账户表数据访问接口。
 */
@Mapper
@DBRouterStrategy(splitTable = true)
public interface IRaffleActivityAccountDao {

    RaffleActivityAccountPO queryByPrimaryId(@Param("id") Long id);

    RaffleActivityAccountPO queryByUserIdAndActivityId(@Param("userId") String userId, @Param("activityId") Long activityId);

    /** 新增记录，返回影响行数并回填自增ID。 */
    @DBRouter("userId")
    int insert(RaffleActivityAccountPO po);

}
