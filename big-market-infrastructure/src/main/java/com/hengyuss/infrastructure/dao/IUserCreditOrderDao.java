package com.hengyuss.infrastructure.dao;

import cn.bugstack.middleware.db.router.annotation.DBRouter;
import cn.bugstack.middleware.db.router.annotation.DBRouterStrategy;
import com.hengyuss.infrastructure.dao.po.UserCreditOrderPO;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户积分订单数据访问接口。
 */
@Mapper
@DBRouterStrategy(splitTable = true)
public interface IUserCreditOrderDao {

    /** 新增积分订单，返回影响行数并回填自增ID。 */
    @DBRouter(key = "userId")
    int insert(UserCreditOrderPO po);

    /** 根据用户ID和订单ID查询积分订单。 */
    @DBRouter(key = "userId")
    UserCreditOrderPO queryByOrderId(UserCreditOrderPO po);

    /** 根据用户ID和业务防重ID查询积分订单。 */
    @DBRouter(key = "userId")
    UserCreditOrderPO queryByOutBusinessNo(UserCreditOrderPO po);

}
