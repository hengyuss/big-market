package com.hengyuss.infrastructure.dao;

import cn.bugstack.middleware.db.router.annotation.DBRouter;
import cn.bugstack.middleware.db.router.annotation.DBRouterStrategy;
import com.hengyuss.infrastructure.dao.po.UserRaffleOrderPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 用户抽奖订单数据访问接口。
 */
@Mapper
@DBRouterStrategy(splitTable = true)
public interface IUserRaffleOrderDao {

    int insert(UserRaffleOrderPO po);

    @DBRouter(key = "userId")
    UserRaffleOrderPO queryNoUsedRaffleOrder(UserRaffleOrderPO userRaffleOrderReq);

    @DBRouter
    int updateUserRaffleOrderStateUsed(UserRaffleOrderPO userRaffleOrderReq);
}
