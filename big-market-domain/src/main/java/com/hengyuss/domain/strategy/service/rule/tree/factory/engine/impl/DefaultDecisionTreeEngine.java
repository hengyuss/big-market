package com.hengyuss.domain.strategy.service.rule.tree.factory.engine.impl;

import com.hengyuss.domain.strategy.model.vo.RuleLogicCheckTypeVO;
import com.hengyuss.domain.strategy.model.vo.RuleTreeNodeLineVO;
import com.hengyuss.domain.strategy.model.vo.RuleTreeNodeVO;
import com.hengyuss.domain.strategy.model.vo.RuleTreeVO;
import com.hengyuss.domain.strategy.service.rule.tree.ILogicTreeNode;
import com.hengyuss.domain.strategy.service.rule.tree.factory.DefaultTreeFactory;
import com.hengyuss.domain.strategy.service.rule.tree.factory.engine.IDecisionTreeEngine;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Map;

@Slf4j
public class DefaultDecisionTreeEngine implements IDecisionTreeEngine {


    private final Map<String, ILogicTreeNode> logicTreeNodeMap;

    private final RuleTreeVO ruleTreeVO;

    public DefaultDecisionTreeEngine(Map<String, ILogicTreeNode> logicTreeNodeMap, RuleTreeVO ruleTreeVO) {
        this.logicTreeNodeMap = logicTreeNodeMap;
        this.ruleTreeVO = ruleTreeVO;
    }


    @Override
    public DefaultTreeFactory.StrategyAwardVO process(String userId, Long strategyId, Integer awardId) {
        DefaultTreeFactory.StrategyAwardVO strategyAwardVO = null;
        String nextNodeKey = ruleTreeVO.getTreeRootRuleNode();
        Map<String, RuleTreeNodeVO> ruleTreeNodeMap = ruleTreeVO.getTreeNodeMap();
        RuleTreeNodeVO ruleTreeNode = ruleTreeNodeMap.get(nextNodeKey);

        while (null != nextNodeKey) {
            String ruleKey = ruleTreeNode.getRuleKey();
            ILogicTreeNode logicTreeNode = logicTreeNodeMap.get(ruleKey);
            String ruleValue = ruleTreeNode.getRuleValue();
            DefaultTreeFactory.StrategyActionEntity strategyActionEntity = logicTreeNode.logic(userId, strategyId, awardId, ruleValue);
            RuleLogicCheckTypeVO ruleLogicCheckType = strategyActionEntity.getRuleLogicCheckTypeVO();
            strategyAwardVO = strategyActionEntity.getStrategyAwardVO();

            // 当前规则已经接管流程并给出最终奖品时，结果已经确定，无需继续匹配规则边。
            // 只判断 TAKE_OVER 不够：例如次数锁接管后没有奖品结果，仍需进入兜底节点。
            if (RuleLogicCheckTypeVO.TAKE_OVER.equals(ruleLogicCheckType)
                    && null != strategyAwardVO) {
                return strategyAwardVO;
            }

            nextNodeKey = nextNodeKey(ruleLogicCheckType.getCode(), ruleTreeNode.getTreeNodeLineVoList());
            ruleTreeNode = ruleTreeNodeMap.get(nextNodeKey);
        }


        return strategyAwardVO;
    }

    private String nextNodeKey(String matterValue, List<RuleTreeNodeLineVO> treeNodeLineVoList) {
        if (null == treeNodeLineVoList || treeNodeLineVoList.isEmpty()) return null;
        for (RuleTreeNodeLineVO ruleTreeNodeLine : treeNodeLineVoList) {
            if (decisionLogic(matterValue, ruleTreeNodeLine)) {
                return ruleTreeNodeLine.getRuleNodeTo();
            }
        }
        throw new RuntimeException("决策树引擎，nextNode 计算失败，未找到可执行节点！");
    }


    public boolean decisionLogic(String matterValue, RuleTreeNodeLineVO nodeLine) {
        switch (nodeLine.getRuleLimitType()) {
            case EQUAL:
                return matterValue.equals(nodeLine.getRuleLimitValue().getCode());
            // 以下规则暂时不需要实现
            case GT:
            case LT:
            case GE:
            case LE:
            default:
                return false;
        }
    }

}
