package com.hengyuss.infrastructure.dao;

import cn.bugstack.middleware.db.router.annotation.DBRouter;
import cn.bugstack.middleware.db.router.annotation.DBRouterStrategy;
import com.hengyuss.infrastructure.dao.po.RaffleActivityOrderPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 抽奖活动单数据访问接口。
 */
@Mapper
@DBRouterStrategy(splitTable = true)
public interface IRaffleActivityOrderDao {

    RaffleActivityOrderPO queryByPrimaryId(@Param("id") Long id);

    RaffleActivityOrderPO queryByOrderId(@Param("orderId") String orderId);

    RaffleActivityOrderPO queryByOutBusinessNo(@Param("outBusinessNo") String outBusinessNo);

    /** 新增记录，返回影响行数并回填自增ID。 */
    @DBRouter(key = "userId")
    int insert(RaffleActivityOrderPO po);

    @DBRouter
  RaffleActivityOrderPO queryRaffleActivityOrder(RaffleActivityOrderPO raffleActivityOrderReq);

  int updateOrderCompleted(RaffleActivityOrderPO raffleActivityOrderReq);

  @DBRouter
  RaffleActivityOrderPO queryUnpaidActivityOrder(RaffleActivityOrderPO raffleActivityOrderReq);
}
