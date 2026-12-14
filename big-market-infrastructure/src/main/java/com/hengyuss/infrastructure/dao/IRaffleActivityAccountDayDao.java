package com.hengyuss.infrastructure.dao;

import cn.bugstack.middleware.db.router.annotation.DBRouter;
import com.hengyuss.infrastructure.dao.po.RaffleActivityAccountDayPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 抽奖活动账户日次数数据访问接口。
 */
@Mapper
public interface IRaffleActivityAccountDayDao {

    RaffleActivityAccountDayPO queryByPrimaryId(@Param("id") Long id);

    RaffleActivityAccountDayPO queryByUserIdAndActivityIdAndDay(@Param("userId") String userId,
                                                                 @Param("activityId") Long activityId,
                                                                 @Param("day") String day);

    /** 新增记录，返回影响行数并回填自增ID。 */
    @DBRouter(key = "userId")
    int insert(RaffleActivityAccountDayPO po);

    @DBRouter
    RaffleActivityAccountDayPO queryActivityAccountDayByUserId(RaffleActivityAccountDayPO raffleActivityAccountDayReq);

    int updateActivityAccountDaySubtractionQuota(RaffleActivityAccountDayPO build);

    void insertActivityAccountDay(RaffleActivityAccountDayPO build);

  void addAccountQuota(RaffleActivityAccountDayPO raffleActivityAccountDay);

  @DBRouter
  Integer queryRaffleActivityAccountDayPartakeCount(RaffleActivityAccountDayPO raffleActivityAccountDay);
}
