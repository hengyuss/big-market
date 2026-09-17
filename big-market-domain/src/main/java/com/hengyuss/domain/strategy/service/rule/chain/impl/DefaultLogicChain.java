package com.hengyuss.domain.strategy.service.rule.chain.impl;

import com.hengyuss.domain.strategy.service.armory.IStrategyDispatch;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

@Slf4j
@Component("default")
public class DefaultLogicChain extends AbstractLogicChain {


    @Resource
    IStrategyDispatch strategyDispatch;

    @Override
    public Integer logic(String userId, Long strategyId) {
        return strategyDispatch.getRandomAwardId(strategyId);
    }

    @Override
    protected String getRuleModel() {
        return "default";
    }
}
