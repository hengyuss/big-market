package com.hengyuss.infrastructure.dao;

import com.hengyuss.infrastructure.dao.po.DailyBehaviorRebatePO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 日常行为返利活动配置数据访问接口。
 */
@Mapper
public interface IDailyBehaviorRebateDao {

    DailyBehaviorRebatePO queryByPrimaryId(@Param("id") Long id);

    List<DailyBehaviorRebatePO> queryByBehaviorType(@Param("behaviorType") String behaviorType);

    /** 新增记录，返回影响行数并回填自增ID。 */
    int insert(DailyBehaviorRebatePO po);

  List<DailyBehaviorRebatePO> queryDailyBehaviorRebateByBehaviorType(String code);
}
