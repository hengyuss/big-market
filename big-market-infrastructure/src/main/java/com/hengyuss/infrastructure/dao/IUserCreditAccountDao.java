package com.hengyuss.infrastructure.dao;

import cn.bugstack.middleware.db.router.annotation.DBRouter;
import com.hengyuss.infrastructure.dao.po.UserCreditAccountPO;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户积分账户数据访问接口。
 */
@Mapper
public interface IUserCreditAccountDao {

    @DBRouter(key = "userId")
    UserCreditAccountPO queryByUserId(UserCreditAccountPO po);

    /** 新增积分账户，返回影响行数并回填自增ID。 */
    @DBRouter(key = "userId")
    int insert(UserCreditAccountPO po);

    /** 原子累加总积分和可用积分。 */
    @DBRouter(key = "userId")
    int updateAddAmount(UserCreditAccountPO po);

  UserCreditAccountPO queryUserCreditAccount(UserCreditAccountPO userCreditAccountReq);
}
