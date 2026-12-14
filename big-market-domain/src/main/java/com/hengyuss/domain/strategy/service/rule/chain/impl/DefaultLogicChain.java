package com.hengyuss.domain.strategy.service.rule.chain.impl;

import com.hengyuss.domain.strategy.service.armory.IStrategyDispatch;
import com.hengyuss.domain.strategy.service.rule.chain.factory.DefaultLogicChainFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

@Slf4j
@Component("default")
public class DefaultLogicChain extends AbstractLogicChain {


    @Resource
    IStrategyDispatch strategyDispatch;

    @Override
    public DefaultLogicChainFactory.StrategyAwardVO logic(String userId, Long strategyId) {
        Integer awardId = strategyDispatch.getRandomAwardId(strategyId);
        return DefaultLogicChainFactory.StrategyAwardVO.builder()
                .awardId(awardId)
                .logicModel(DefaultLogicChainFactory.LogicModel.RULE_DEFAULT.getCode())
                .build();
    }

    @Override
    protected String getRuleModel() {
        return "default";
    }
}
