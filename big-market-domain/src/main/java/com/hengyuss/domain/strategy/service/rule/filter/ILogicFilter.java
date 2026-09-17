package com.hengyuss.domain.strategy.service.rule.filter;

import com.hengyuss.domain.strategy.model.entity.RuleActionEntity;
import com.hengyuss.domain.strategy.model.entity.RuleMatterEntity;

public interface ILogicFilter<T extends RuleActionEntity.RaffleEntity> {

    RuleActionEntity<T> filter(RuleMatterEntity ruleMatterEntity);
}
