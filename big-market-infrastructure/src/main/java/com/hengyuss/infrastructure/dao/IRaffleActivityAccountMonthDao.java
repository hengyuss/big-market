package com.hengyuss.infrastructure.dao;

import cn.bugstack.middleware.db.router.annotation.DBRouter;
import com.hengyuss.infrastructure.dao.po.RaffleActivityAccountMonthPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 抽奖活动账户月次数数据访问接口。
 */
@Mapper
public interface IRaffleActivityAccountMonthDao {

    RaffleActivityAccountMonthPO queryByPrimaryId(@Param("id") Long id);

    RaffleActivityAccountMonthPO queryByUserIdAndActivityIdAndMonth(@Param("userId") String userId,
                                                                     @Param("activityId") Long activityId,
                                                                     @Param("month") String month);

    /** 新增记录，返回影响行数并回填自增ID。 */
    @DBRouter(key = "userId")
    int insert(RaffleActivityAccountMonthPO po);

    @DBRouter
    RaffleActivityAccountMonthPO queryActivityAccountMonthByUserId(RaffleActivityAccountMonthPO raffleActivityAccountMonthReq);

    void insertActivityAccountMonth(RaffleActivityAccountMonthPO build);

    int updateActivityAccountMonthSubtractionQuota(RaffleActivityAccountMonthPO build);

  void addAccountQuota(RaffleActivityAccountMonthPO raffleActivityAccountMonth);
}
