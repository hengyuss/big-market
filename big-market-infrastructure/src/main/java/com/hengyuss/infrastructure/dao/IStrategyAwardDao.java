package com.hengyuss.infrastructure.dao;

import com.hengyuss.domain.strategy.model.entity.StrategyAwardEntity;
import com.hengyuss.infrastructure.dao.po.StrategyAwardPO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface IStrategyAwardDao {
    StrategyAwardPO queryByPrimaryId(Long id);

    List<StrategyAwardPO> queryStrategyListByStrategyId(Long strategyId);

    String queryStrategyRuleModels(StrategyAwardPO po);

    void updateStrategyAwardStock(StrategyAwardEntity entity);

    StrategyAwardPO queryStrategyAward(StrategyAwardPO strategyAwardReq);
}
