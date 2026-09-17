package com.hengyuss.domain.strategy.service.rule.chain.factory;

import com.hengyuss.domain.strategy.model.entity.StrategyEntity;
import com.hengyuss.domain.strategy.repository.IStrategyRepository;
import com.hengyuss.domain.strategy.service.rule.chain.ILogicChain;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class DefaultLogicChainFactory {


    private Map<String, ILogicChain> logicChainMap;
    private IStrategyRepository repository;


    public DefaultLogicChainFactory(Map<String, ILogicChain> logicChainMap, IStrategyRepository repository) {
        this.logicChainMap = logicChainMap;
        this.repository = repository;
    }

    public ILogicChain openLogicChain(Long strategyId) {
        StrategyEntity strategyEntity = repository.queryStrategyEntityByStrategyId(strategyId);
        String[] ruleModels = strategyEntity.ruleModels();
        if (null == ruleModels || 0 == ruleModels.length) return logicChainMap.get("default");
        ILogicChain logicChain = logicChainMap.get(ruleModels[0]);
        ILogicChain current = logicChain;
        for (int i = 1; i < ruleModels.length; i++) {
            current.appendLogic(logicChainMap.get(ruleModels[i]));
            current = current.next();
        }
        current.appendLogic(logicChainMap.get("default"));
        return logicChain;
    }

}
