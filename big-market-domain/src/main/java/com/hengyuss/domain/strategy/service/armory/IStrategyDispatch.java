package com.hengyuss.domain.strategy.service.armory;

public interface IStrategyDispatch {

    Integer getRandomAwardId(Long strategyId);

    Integer getRandomAwardId(Long strategyId, String ruleWeightValue);

    boolean substractionAwardStock(Long strategyId, Long awardId);
}
