package com.hengyuss.infrastructure.dao;

import com.hengyuss.infrastructure.dao.po.StrategyRulePO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface IStrategyRuleDao {
    StrategyRulePO queryByPrimaryId(Long id);

    StrategyRulePO queryByStrategyIdAndRuleModel(Long strategyId, String ruleModel);

    String queryStrategyRuleValue(Long strategyId, Integer awardId, String ruleModel);

    String queryStrategyRuleValueByPO(StrategyRulePO strategyRule);

}
