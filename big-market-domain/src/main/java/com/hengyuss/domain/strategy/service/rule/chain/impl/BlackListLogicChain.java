package com.hengyuss.domain.strategy.service.rule.chain.impl;

import com.hengyuss.domain.strategy.repository.IStrategyRepository;
import com.hengyuss.domain.strategy.service.rule.chain.factory.DefaultLogicChainFactory;
import com.hengyuss.types.common.Constants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

@Slf4j
@Component("rule_blacklist")
public class BlackListLogicChain extends AbstractLogicChain {

    @Resource
    private IStrategyRepository repository;


    @Override
    protected String getRuleModel() {
        return "rule_blacklist";
    }

    @Override
    public DefaultLogicChainFactory.StrategyAwardVO logic(String userId, Long strategyId) {

        String ruleValue = repository.queryStrategyRuleValue(strategyId, null, this.getRuleModel());

        String[] splitRuleValue = ruleValue.split(Constants.COLON);
        Integer awardId = Integer.parseInt(splitRuleValue[0]);

        String[] userBlackIds = splitRuleValue[1].split(Constants.SPLIT);
        for (String userBlackId : userBlackIds) {
            if (userId.equals(userBlackId)) {
                return DefaultLogicChainFactory.StrategyAwardVO.builder()
                        .awardId(awardId)
                        .logicModel(DefaultLogicChainFactory.LogicModel.RULE_BLACKLIST.getCode())
                    .awardRuleValue("0.01,1")
                        .build();
            }
        }

        return next().logic(userId, strategyId);
    }
}
