package com.hengyuss.domain.strategy.service.rule.tree.impl;

import com.hengyuss.domain.strategy.model.vo.RuleLogicCheckTypeVO;
import com.hengyuss.domain.strategy.model.vo.StrategyAwardStockKeyVO;
import com.hengyuss.domain.strategy.repository.IStrategyRepository;
import com.hengyuss.domain.strategy.service.armory.IStrategyDispatch;
import com.hengyuss.domain.strategy.service.rule.tree.ILogicTreeNode;
import com.hengyuss.domain.strategy.service.rule.tree.factory.DefaultTreeFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

@Slf4j
@Component("rule_stock")
public class RuleStockTreeNode implements ILogicTreeNode {

    @Resource
    IStrategyDispatch strategyDispatch;
    @Resource
    IStrategyRepository strategyRepository;

    @Override
    public DefaultTreeFactory.StrategyActionEntity logic(String userId, Long strategyId, Integer awardId, String ruleValue) {
        boolean decrStockSuccess = strategyDispatch.substractionAwardStock(strategyId, awardId.longValue());
        if (decrStockSuccess){
            strategyRepository.awardStockConsumeSendQueue(StrategyAwardStockKeyVO.builder()
                    .strategyId(strategyId)
                    .awardId(awardId)
                    .build());

            return DefaultTreeFactory.StrategyActionEntity.builder()
                    .ruleLogicCheckTypeVO(RuleLogicCheckTypeVO.TAKE_OVER)
                    .strategyAwardVO(DefaultTreeFactory.StrategyAwardVO.builder().awardId(awardId).build())
                    .build();
        }

        return DefaultTreeFactory.StrategyActionEntity.builder()
                .ruleLogicCheckTypeVO(RuleLogicCheckTypeVO.ALLOW)
                .build();
    }
}
