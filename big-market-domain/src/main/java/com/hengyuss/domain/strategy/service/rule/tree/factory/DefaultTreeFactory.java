package com.hengyuss.domain.strategy.service.rule.tree.factory;

import com.hengyuss.domain.strategy.model.vo.RuleLogicCheckTypeVO;
import com.hengyuss.domain.strategy.model.vo.RuleTreeVO;
import com.hengyuss.domain.strategy.service.rule.tree.ILogicTreeNode;
import com.hengyuss.domain.strategy.service.rule.tree.factory.engine.IDecisionTreeEngine;
import com.hengyuss.domain.strategy.service.rule.tree.factory.engine.impl.DefaultDecisionTreeEngine;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class DefaultTreeFactory {

    private final Map<String, ILogicTreeNode> logicTreeNodeMap;

    public DefaultTreeFactory(Map<String, ILogicTreeNode> logicTreeNodeMap){
        this.logicTreeNodeMap = logicTreeNodeMap;
    }

    public IDecisionTreeEngine openLogicTree(RuleTreeVO ruleTreeVO){
        return new DefaultDecisionTreeEngine(logicTreeNodeMap, ruleTreeVO);
    }



    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    @Builder
    public static class StrategyActionEntity{
     private RuleLogicCheckTypeVO ruleLogicCheckTypeVO;
     private StrategyAwardVO strategyAwardVO;
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    @Builder
    public static class StrategyAwardVO {
        private Integer awardId;
        private String ruleValue;
    }


}
