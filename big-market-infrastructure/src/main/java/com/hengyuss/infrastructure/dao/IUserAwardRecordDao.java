package com.hengyuss.infrastructure.dao;

import cn.bugstack.middleware.db.router.annotation.DBRouter;
import cn.bugstack.middleware.db.router.annotation.DBRouterStrategy;
import com.hengyuss.infrastructure.dao.po.UserAwardRecordPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 用户中奖记录数据访问接口。
 */
@Mapper
@DBRouterStrategy(splitTable = true)
public interface IUserAwardRecordDao {

  UserAwardRecordPO queryByPrimaryId(@Param("id") Long id);

  @DBRouter(key = "userId")
  UserAwardRecordPO queryByOrderId(UserAwardRecordPO userAwardRecordReq);

  /**
   * 新增记录，返回影响行数并回填自增ID。
   */
  @DBRouter(key = "userId")
  int insert(UserAwardRecordPO po);

  @DBRouter
  int updateAwardRecordCompletedState(UserAwardRecordPO userAwardRecordReq);

}
