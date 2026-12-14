package com.hengyuss.test.infrastructure.repository;

import static org.junit.Assert.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hengyuss.domain.strategy.model.entity.StrategyEntity;
import com.hengyuss.domain.strategy.model.vo.RuleTreeVO;
import com.hengyuss.domain.strategy.model.vo.StrategyRuleModelVo;
import com.hengyuss.infrastructure.dao.IRuleTreeDao;
import com.hengyuss.infrastructure.dao.IRuleTreeNodeDao;
import com.hengyuss.infrastructure.dao.IRuleTreeNodeLineDao;
import com.hengyuss.infrastructure.dao.IStrategyAwardDao;
import com.hengyuss.infrastructure.dao.IStrategyDao;
import com.hengyuss.infrastructure.dao.po.RuleTreeNodeLinePO;
import com.hengyuss.infrastructure.dao.po.RuleTreeNodePO;
import com.hengyuss.infrastructure.dao.po.RuleTreePO;
import com.hengyuss.infrastructure.dao.po.StrategyAwardPO;
import com.hengyuss.infrastructure.dao.po.StrategyPO;
import com.hengyuss.infrastructure.repository.StrategyRepository;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

public class StrategyRepositoryConfigCacheTest {

    @Test
    public void shouldCacheStrategyAndAwardRuleModelUntilExplicitClear() {
        IStrategyDao strategyDao = mock(IStrategyDao.class);
        IStrategyAwardDao strategyAwardDao = mock(IStrategyAwardDao.class);

        StrategyPO strategyPO = new StrategyPO();
        strategyPO.setStrategyId(100006L);
        strategyPO.setStrategyDesc("test strategy");
        strategyPO.setRuleModels("rule_blacklist,rule_weight");
        when(strategyDao.queryByStrategyId(100006L)).thenReturn(strategyPO);
        when(strategyAwardDao.queryStrategyRuleModels(
                org.mockito.ArgumentMatchers.any(StrategyAwardPO.class)))
                .thenReturn("rule_lock");

        StrategyRepository repository = new StrategyRepository();
        ReflectionTestUtils.setField(repository, "strategyDao", strategyDao);
        ReflectionTestUtils.setField(repository, "strategyAwardDao", strategyAwardDao);
        ReflectionTestUtils.setField(repository, "strategyConfigLocalCacheEnabled", true);

        StrategyEntity firstStrategy = repository.queryStrategyEntityByStrategyId(100006L);
        StrategyEntity secondStrategy = repository.queryStrategyEntityByStrategyId(100006L);
        StrategyRuleModelVo firstRule =
                repository.queryStrategyStrategyRuleModelVo(100006L, 101);
        StrategyRuleModelVo secondRule =
                repository.queryStrategyStrategyRuleModelVo(100006L, 101);

        assertSame(firstStrategy, secondStrategy);
        assertSame(firstRule, secondRule);
        verify(strategyDao, times(1)).queryByStrategyId(100006L);
        verify(strategyAwardDao, times(1)).queryStrategyRuleModels(
                org.mockito.ArgumentMatchers.any(StrategyAwardPO.class));

        repository.clearStrategyConfigCache();
        repository.queryStrategyEntityByStrategyId(100006L);
        repository.queryStrategyStrategyRuleModelVo(100006L, 101);

        verify(strategyDao, times(2)).queryByStrategyId(100006L);
        verify(strategyAwardDao, times(2)).queryStrategyRuleModels(
                org.mockito.ArgumentMatchers.any(StrategyAwardPO.class));
    }

    @Test
    public void shouldLoadRuleTreeOnceAndReloadAfterExplicitClear() {
        IRuleTreeDao treeDao = mock(IRuleTreeDao.class);
        IRuleTreeNodeDao nodeDao = mock(IRuleTreeNodeDao.class);
        IRuleTreeNodeLineDao lineDao = mock(IRuleTreeNodeLineDao.class);

        RuleTreePO tree = new RuleTreePO();
        tree.setTreeId("rule_lock");
        tree.setTreeRootRuleKey("root");

        RuleTreeNodePO root = new RuleTreeNodePO();
        root.setTreeId("rule_lock");
        root.setRuleKey("root");
        RuleTreeNodePO leaf = new RuleTreeNodePO();
        leaf.setTreeId("rule_lock");
        leaf.setRuleKey("leaf");

        RuleTreeNodeLinePO line = new RuleTreeNodeLinePO();
        line.setTreeId("rule_lock");
        line.setRuleNodeFrom("root");
        line.setRuleNodeTo("leaf");
        line.setRuleLimitType("EQUAL");
        line.setRuleLimitValue("ALLOW");

        when(treeDao.queryRuleTreeByTreeId("rule_lock")).thenReturn(tree);
        when(nodeDao.queryRuleNodeByTreeId("rule_lock"))
                .thenReturn(Arrays.asList(root, leaf));
        when(lineDao.queryRuleNodeLineByTreeId("rule_lock"))
                .thenReturn(Collections.singletonList(line));

        StrategyRepository repository = new StrategyRepository();
        ReflectionTestUtils.setField(repository, "ruleTreeDao", treeDao);
        ReflectionTestUtils.setField(repository, "ruleTreeNodeDao", nodeDao);
        ReflectionTestUtils.setField(repository, "ruleTreeNodeLineDao", lineDao);
        ReflectionTestUtils.setField(repository, "strategyConfigLocalCacheEnabled", true);

        RuleTreeVO first = repository.queryRuleTreeVOByTreeId("rule_lock");
        RuleTreeVO second = repository.queryRuleTreeVOByTreeId("rule_lock");

        assertSame(first, second);
        verify(treeDao, times(1)).queryRuleTreeByTreeId("rule_lock");
        verify(nodeDao, times(1)).queryRuleNodeByTreeId("rule_lock");
        verify(lineDao, times(1)).queryRuleNodeLineByTreeId("rule_lock");

        repository.clearStrategyConfigCache();
        repository.queryRuleTreeVOByTreeId("rule_lock");

        verify(treeDao, times(2)).queryRuleTreeByTreeId("rule_lock");
        verify(nodeDao, times(2)).queryRuleNodeByTreeId("rule_lock");
        verify(lineDao, times(2)).queryRuleNodeLineByTreeId("rule_lock");
    }

    @Test(expected = UnsupportedOperationException.class)
    public void shouldPublishRuleTreeCollectionsAsReadOnly() {
        IRuleTreeDao treeDao = mock(IRuleTreeDao.class);
        IRuleTreeNodeDao nodeDao = mock(IRuleTreeNodeDao.class);
        IRuleTreeNodeLineDao lineDao = mock(IRuleTreeNodeLineDao.class);

        RuleTreePO tree = new RuleTreePO();
        tree.setTreeId("rule_lock");
        tree.setTreeRootRuleKey("root");
        RuleTreeNodePO root = new RuleTreeNodePO();
        root.setRuleKey("root");

        when(treeDao.queryRuleTreeByTreeId("rule_lock")).thenReturn(tree);
        when(nodeDao.queryRuleNodeByTreeId("rule_lock"))
                .thenReturn(Collections.singletonList(root));
        when(lineDao.queryRuleNodeLineByTreeId("rule_lock"))
                .thenReturn(Collections.emptyList());

        StrategyRepository repository = new StrategyRepository();
        ReflectionTestUtils.setField(repository, "ruleTreeDao", treeDao);
        ReflectionTestUtils.setField(repository, "ruleTreeNodeDao", nodeDao);
        ReflectionTestUtils.setField(repository, "ruleTreeNodeLineDao", lineDao);
        ReflectionTestUtils.setField(repository, "strategyConfigLocalCacheEnabled", true);

        repository.queryRuleTreeVOByTreeId("rule_lock")
                .getTreeNodeMap()
                .clear();
    }
}
