package com.hengyuss.domain.strategy.service.rule.chain;

public interface ILogicChain {

    Integer logic(String userId, Long strategyId);

    ILogicChain next();

    void appendLogic(ILogicChain next);
}
