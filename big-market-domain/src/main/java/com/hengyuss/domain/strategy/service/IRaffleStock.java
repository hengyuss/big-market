package com.hengyuss.domain.strategy.service;

import com.hengyuss.domain.strategy.model.vo.StrategyAwardStockKeyVO;

public interface IRaffleStock {

    StrategyAwardStockKeyVO takeQueue();

    void updateStrategyAwardStock(Long strategyId, Integer awardId);
}
