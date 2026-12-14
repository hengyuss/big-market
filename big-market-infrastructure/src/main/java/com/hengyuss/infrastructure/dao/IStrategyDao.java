package com.hengyuss.infrastructure.dao;

import com.hengyuss.infrastructure.dao.po.StrategyPO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface IStrategyDao {
    StrategyPO queryByPrimaryId(Long id);

    StrategyPO queryByStrategyId(Long strategyId);
}
