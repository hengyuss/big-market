package com.hengyuss.domain.strategy.service.rule.filter.impl;

import com.hengyuss.domain.strategy.model.entity.RuleActionEntity;
import com.hengyuss.domain.strategy.model.entity.RuleMatterEntity;
import com.hengyuss.domain.strategy.model.vo.RuleLogicCheckTypeVO;
import com.hengyuss.domain.strategy.repository.IStrategyRepository;
import com.hengyuss.domain.strategy.service.annotation.LogicStrategy;
import com.hengyuss.domain.strategy.service.rule.filter.ILogicFilter;
import com.hengyuss.domain.strategy.service.rule.filter.factory.DefaultLogicFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

@Slf4j
@Component
@LogicStrategy(logicMode = DefaultLogicFactory.LogicModel.RULE_LOCK)
public class RuleLockLogicFilter implements ILogicFilter<RuleActionEntity.RaffleCenterEntity> {

    @Resource
    private IStrategyRepository repository;

    private Integer userRaffleCount = 0;

    @Override
    public RuleActionEntity<RuleActionEntity.RaffleCenterEntity> filter(RuleMatterEntity ruleMatterEntity) {
        log.info("规则中过滤-----------------");
        Long strategyId = ruleMatterEntity.getStrategyId();
        Integer awardId = ruleMatterEntity.getAwardId();
        String ruleModel = ruleMatterEntity.getRuleModel();
        String ruleValue = repository.queryStrategyRuleValue(strategyId, awardId, ruleModel);
        if (userRaffleCount >= Integer.parseInt(ruleValue)) {
            return RuleActionEntity.<RuleActionEntity.RaffleCenterEntity>builder()
                    .code(RuleLogicCheckTypeVO.ALLOW.getCode())
                    .info(RuleLogicCheckTypeVO.ALLOW.getInfo())
                    .ruleModel(ruleModel)
                    .build();
        }
        return RuleActionEntity.<RuleActionEntity.RaffleCenterEntity>builder()
                .code(RuleLogicCheckTypeVO.TAKE_OVER.getCode())
                .info(RuleLogicCheckTypeVO.TAKE_OVER.getInfo())
                .ruleModel(ruleModel)
                .build();
    }
}
