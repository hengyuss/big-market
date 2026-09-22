package com.hengyuss.domain.strategy.service.rule.tree.impl;

import com.hengyuss.domain.strategy.model.vo.RuleLogicCheckTypeVO;
import com.hengyuss.domain.strategy.service.rule.tree.ILogicTreeNode;
import com.hengyuss.domain.strategy.service.rule.tree.factory.DefaultTreeFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component("rule_lock")
public class RuleLockTreeNode implements ILogicTreeNode {

    private Long userRaffleCount = 0L;

    @Override
    public DefaultTreeFactory.StrategyActionEntity logic(String userId, Long strategyId, Integer awardId, String ruleValue) {

        if (userRaffleCount >= Long.parseLong(ruleValue)){
            return DefaultTreeFactory.StrategyActionEntity.builder()
                    .ruleLogicCheckTypeVO(RuleLogicCheckTypeVO.ALLOW)
                    .strategyAwardVO(DefaultTreeFactory.StrategyAwardVO.builder().awardId(awardId).ruleValue(ruleValue).build())
                    .build();
        }

        return DefaultTreeFactory.StrategyActionEntity.builder()
                .ruleLogicCheckTypeVO(RuleLogicCheckTypeVO.TAKE_OVER)
                .build();
    }

}

