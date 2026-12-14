package com.hengyuss.infrastructure.dao;

import cn.bugstack.middleware.db.router.annotation.DBRouter;
import com.hengyuss.domain.activity.model.entity.RaffleActivityAccountEntity;
import com.hengyuss.infrastructure.dao.po.RaffleActivityAccountPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 抽奖活动账户表数据访问接口。
 */
@Mapper
public interface IRaffleActivityAccountDao {

    RaffleActivityAccountPO queryByPrimaryId(@Param("id") Long id);

    RaffleActivityAccountPO queryByUserIdAndActivityId(@Param("userId") String userId, @Param("activityId") Long activityId);

    /** 新增记录，返回影响行数并回填自增ID。 */
    @DBRouter(key = "userId")
    int insert(RaffleActivityAccountPO po);

    /** 累加账户总额度和剩余额度。 */
    @DBRouter(key = "userId")
    int updateAccountQuota(RaffleActivityAccountPO po);

    @DBRouter
    RaffleActivityAccountPO queryActivityAccountByUserId(RaffleActivityAccountPO raffleActivityAccountReq);

    void updateActivityAccountMonthSurplusImageQuota(RaffleActivityAccountPO build);

    void updateActivityAccountDaySurplusImageQuota(RaffleActivityAccountPO build);

    int updateActivityAccountSubtractionQuota(RaffleActivityAccountEntity build);

  RaffleActivityAccountPO queryAccountByUserId(RaffleActivityAccountPO raffleActivityAccount);
}
