package com.hengyuss.infrastructure.dao;

import cn.bugstack.middleware.db.router.annotation.DBRouter;
import cn.bugstack.middleware.db.router.annotation.DBRouterStrategy;
import com.hengyuss.infrastructure.dao.po.UserBehaviorRebateOrderPO;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户行为返利流水订单数据访问接口。
 */
@Mapper
@DBRouterStrategy(splitTable = true)
public interface IUserBehaviorRebateOrderDao {

    /** 新增记录，返回影响行数并回填自增ID。 */
    @DBRouter(key = "userId")
    int insert(UserBehaviorRebateOrderPO po);

    @DBRouter(key = "userId")
    UserBehaviorRebateOrderPO queryByOrderId(UserBehaviorRebateOrderPO po);

    @DBRouter(key = "userId")
    UserBehaviorRebateOrderPO queryByBizId(UserBehaviorRebateOrderPO po);

}
