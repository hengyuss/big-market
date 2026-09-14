package com.hengyuss.infrastructure.dao;

import com.hengyuss.infrastructure.dao.po.StrategyAwardPO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface IStrategyAwardDao {
    StrategyAwardPO queryByPrimaryId(Long id);
}
