package com.hengyuss.infrastructure.dao;

import com.hengyuss.infrastructure.dao.po.StrategyRulePO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface IStrategyRuleDao {
    StrategyRulePO queryByPrimaryId(Long id);

    StrategyRulePO queryByStrategyIdAndRuleModel(
        @Param("strategyId") Long strategyId,
        @Param("ruleModel") String ruleModel);

    String queryStrategyRuleValue(
        @Param("strategyId") Long strategyId,
        @Param("awardId") Integer awardId,
        @Param("ruleModel") String ruleModel);

    String queryStrategyRuleValueByPO(StrategyRulePO strategyRule);

}
