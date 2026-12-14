package com.hengyuss.test.domain.strategy;

import com.hengyuss.domain.strategy.model.vo.RuleLimitTypeVO;
import com.hengyuss.domain.strategy.model.vo.RuleLogicCheckTypeVO;
import com.hengyuss.domain.strategy.model.vo.RuleTreeNodeLineVO;
import com.hengyuss.domain.strategy.model.vo.RuleTreeNodeVO;
import com.hengyuss.domain.strategy.model.vo.RuleTreeVO;
import com.hengyuss.domain.strategy.service.rule.tree.ILogicTreeNode;
import com.hengyuss.domain.strategy.service.rule.tree.factory.DefaultTreeFactory;
import com.hengyuss.domain.strategy.service.rule.tree.factory.engine.impl.DefaultDecisionTreeEngine;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.junit.Assert;
import org.junit.Test;

public class DefaultDecisionTreeEngineTest {

    @Test
    public void shouldReturnSelectedAwardWhenStockNodeTakesOver() {
        ILogicTreeNode stockNode = (userId, strategyId, awardId, ruleValue) ->
                DefaultTreeFactory.StrategyActionEntity.builder()
                        .ruleLogicCheckTypeVO(RuleLogicCheckTypeVO.TAKE_OVER)
                        .strategyAwardVO(DefaultTreeFactory.StrategyAwardVO.builder()
                                .awardId(102)
                                .build())
                        .build();

        ILogicTreeNode luckAwardNode = (userId, strategyId, awardId, ruleValue) -> {
            Assert.fail("库存扣减成功后不应该进入兜底节点");
            return null;
        };

        RuleTreeNodeLineVO allowToLuckAward = RuleTreeNodeLineVO.builder()
                .ruleNodeFrom("rule_stock")
                .ruleNodeTo("rule_luck_award")
                .ruleLimitType(RuleLimitTypeVO.EQUAL)
                .ruleLimitValue(RuleLogicCheckTypeVO.ALLOW)
                .build();

        RuleTreeNodeVO stockTreeNode = RuleTreeNodeVO.builder()
                .ruleKey("rule_stock")
                .treeNodeLineVoList(Collections.singletonList(allowToLuckAward))
                .build();

        RuleTreeNodeVO luckAwardTreeNode = RuleTreeNodeVO.builder()
                .ruleKey("rule_luck_award")
                .treeNodeLineVoList(Collections.emptyList())
                .build();

        Map<String, RuleTreeNodeVO> treeNodeMap = new HashMap<>();
        treeNodeMap.put("rule_stock", stockTreeNode);
        treeNodeMap.put("rule_luck_award", luckAwardTreeNode);

        RuleTreeVO ruleTree = RuleTreeVO.builder()
                .treeRootRuleNode("rule_stock")
                .treeNodeMap(treeNodeMap)
                .build();

        Map<String, ILogicTreeNode> logicNodeMap = new HashMap<>();
        logicNodeMap.put("rule_stock", stockNode);
        logicNodeMap.put("rule_luck_award", luckAwardNode);

        DefaultDecisionTreeEngine engine = new DefaultDecisionTreeEngine(logicNodeMap, ruleTree);

        DefaultTreeFactory.StrategyAwardVO result =
                engine.process("liergou2", 100006L, 102);

        Assert.assertNotNull(result);
        Assert.assertEquals(Integer.valueOf(102), result.getAwardId());
    }

    @Test
    public void shouldContinueToFallbackWhenTakeOverHasNoAward() {
        ILogicTreeNode lockNode = (userId, strategyId, awardId, ruleValue) ->
                DefaultTreeFactory.StrategyActionEntity.builder()
                        .ruleLogicCheckTypeVO(RuleLogicCheckTypeVO.TAKE_OVER)
                        .build();

        ILogicTreeNode luckAwardNode = (userId, strategyId, awardId, ruleValue) ->
                DefaultTreeFactory.StrategyActionEntity.builder()
                        .ruleLogicCheckTypeVO(RuleLogicCheckTypeVO.ALLOW)
                        .strategyAwardVO(DefaultTreeFactory.StrategyAwardVO.builder()
                                .awardId(101)
                                .build())
                        .build();

        RuleTreeNodeLineVO takeOverToLuckAward = RuleTreeNodeLineVO.builder()
                .ruleNodeFrom("rule_lock")
                .ruleNodeTo("rule_luck_award")
                .ruleLimitType(RuleLimitTypeVO.EQUAL)
                .ruleLimitValue(RuleLogicCheckTypeVO.TAKE_OVER)
                .build();

        RuleTreeNodeVO lockTreeNode = RuleTreeNodeVO.builder()
                .ruleKey("rule_lock")
                .treeNodeLineVoList(Collections.singletonList(takeOverToLuckAward))
                .build();

        RuleTreeNodeVO luckAwardTreeNode = RuleTreeNodeVO.builder()
                .ruleKey("rule_luck_award")
                .treeNodeLineVoList(Collections.emptyList())
                .build();

        Map<String, RuleTreeNodeVO> treeNodeMap = new HashMap<>();
        treeNodeMap.put("rule_lock", lockTreeNode);
        treeNodeMap.put("rule_luck_award", luckAwardTreeNode);

        RuleTreeVO ruleTree = RuleTreeVO.builder()
                .treeRootRuleNode("rule_lock")
                .treeNodeMap(treeNodeMap)
                .build();

        Map<String, ILogicTreeNode> logicNodeMap = new HashMap<>();
        logicNodeMap.put("rule_lock", lockNode);
        logicNodeMap.put("rule_luck_award", luckAwardNode);

        DefaultDecisionTreeEngine engine = new DefaultDecisionTreeEngine(logicNodeMap, ruleTree);

        DefaultTreeFactory.StrategyAwardVO result =
                engine.process("liergou2", 100006L, 105);

        Assert.assertNotNull(result);
        Assert.assertEquals(Integer.valueOf(101), result.getAwardId());
    }
}
