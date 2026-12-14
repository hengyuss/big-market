package com.hengyuss.infrastructure.dao;

import com.hengyuss.infrastructure.dao.po.StrategyAwardPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface IStrategyAwardDao {
    StrategyAwardPO queryByPrimaryId(Long id);

    List<StrategyAwardPO> queryStrategyListByStrategyId(Long strategyId);

    String queryStrategyRuleModels(StrategyAwardPO po);

    StrategyAwardPO queryStrategyAward(StrategyAwardPO strategyAwardReq);

    int syncRedisStock(@Param("poList") List<StrategyAwardPO> poList);
}
