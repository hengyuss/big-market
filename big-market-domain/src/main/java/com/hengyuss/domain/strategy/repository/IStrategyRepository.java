package com.hengyuss.domain.strategy.repository;

import com.hengyuss.domain.strategy.model.entity.StrategyAwardEntity;
import com.hengyuss.domain.strategy.model.entity.StrategyEntity;
import com.hengyuss.domain.strategy.model.entity.StrategyRuleEntity;
import com.hengyuss.domain.strategy.model.vo.RuleTreeVO;
import com.hengyuss.domain.strategy.model.vo.RuleWeightVO;
import com.hengyuss.domain.strategy.model.vo.StrategyAwardStockKeyVO;
import com.hengyuss.domain.strategy.model.vo.StrategyRuleModelVo;

import java.util.List;
import java.util.Map;

public interface IStrategyRepository {

    List<StrategyAwardEntity> queryStrategyAwardList(Long strategyId);

    void storeStrategyAwardSearchRateTables(String key, Integer rateRange, Map<Integer, Integer> strategyAwardSearchMap);

    Integer getRateRange(Long strategyId);

    Integer getRateRange(String key);

    Integer getStrategyAwardAssemble(String key, int rateRange);

    StrategyEntity queryStrategyEntityByStrategyId(Long strategyId);

    StrategyRuleEntity queryStrategyStrategyRule(Long strategyId, String ruleModel);

    String queryStrategyRuleValue(Long strategyId, Integer awardId, String ruleModel);

    StrategyRuleModelVo queryStrategyStrategyRuleModelVo(Long strategyId, Integer awardId);

    RuleTreeVO queryRuleTreeVOByTreeId(String treeId);

    void cacheStrategyAwardCount(String cacheKey, Long awardCount);

    Boolean substractionAwardStock(String cacheKey);

    void awardStockConsumeSendQueue(StrategyAwardStockKeyVO strategyAwardStockKeyVO);

    StrategyAwardStockKeyVO takeStockKeyVOFromQueue();

    void updateStrategyAwardStock(Long strategyId, Integer awardId);

    Long queryStrategyIdByActivityId(Long activityId);

    StrategyAwardEntity queryStrategyAwardEntity(Long strategyId, Integer awardId);

    Integer queryTodayUserRaffleCount(String userId, Long strategyId);

  Integer queryActivityAccountTotalUseCount(String userId, Long strategyId);

  Map<String, Integer> queryAwardRuleLockCount(String[] treeIds);

  List<RuleWeightVO> queryAwardRuleWeight(Long strategyId);

}
