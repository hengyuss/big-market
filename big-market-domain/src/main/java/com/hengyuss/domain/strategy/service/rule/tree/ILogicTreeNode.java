package com.hengyuss.domain.strategy.service.rule.tree;

import com.hengyuss.domain.strategy.service.rule.tree.factory.DefaultTreeFactory;

public interface ILogicTreeNode {

    DefaultTreeFactory.StrategyActionEntity logic(String userId, Long strategyId, Integer awardId, String ruleValue);
}
