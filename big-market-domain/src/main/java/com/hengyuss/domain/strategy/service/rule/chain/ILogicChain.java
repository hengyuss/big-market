package com.hengyuss.domain.strategy.service.rule.chain;

import com.hengyuss.domain.strategy.service.rule.chain.factory.DefaultLogicChainFactory;

public interface ILogicChain {

    DefaultLogicChainFactory.StrategyAwardVO logic(String userId, Long strategyId);

    ILogicChain next();

    void appendLogic(ILogicChain next);
}
