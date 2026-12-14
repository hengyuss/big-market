package com.hengyuss.domain.strategy.repository;

import com.hengyuss.domain.strategy.model.entity.StrategyAwardEntity;
import com.hengyuss.domain.strategy.model.entity.StrategyEntity;
import com.hengyuss.domain.strategy.model.entity.StrategyRuleEntity;
import com.hengyuss.domain.strategy.model.vo.RuleTreeVO;
import com.hengyuss.domain.strategy.model.vo.RuleWeightVO;
import com.hengyuss.domain.strategy.model.vo.StrategyAwardStockTaskStatsVO;
import com.hengyuss.domain.strategy.model.vo.StrategyRuleModelVo;

import java.util.List;
import java.util.Map;

public interface IStrategyRepository {

    List<StrategyAwardEntity> queryStrategyAwardList(Long strategyId);

    /**
     * 查询用于库存装配的最新奖品数据，不使用可能过期的奖品列表缓存。
     */
    List<StrategyAwardEntity> queryStrategyAwardListWithLatestStock(Long strategyId);

    void storeStrategyAwardSearchRateTables(String key, Integer rateRange, Map<Integer, Integer> strategyAwardSearchMap);

    Integer getRateRange(Long strategyId);

    Integer getRateRange(String key);

    Integer getStrategyAwardAssemble(String key, int rateRange);

    StrategyEntity queryStrategyEntityByStrategyId(Long strategyId);

    StrategyRuleEntity queryStrategyStrategyRule(Long strategyId, String ruleModel);

    String queryStrategyRuleValue(Long strategyId, Integer awardId, String ruleModel);

    StrategyRuleModelVo queryStrategyStrategyRuleModelVo(Long strategyId, Integer awardId);

    RuleTreeVO queryRuleTreeVOByTreeId(String treeId);

    /**
     * 清理只读策略配置的本地缓存。
     *
     * <p>策略装配前调用，使数据库中的最新策略、奖品规则和规则树在后续请求中重新加载。</p>
     */
    void clearStrategyConfigCache();

    void cacheStrategyAwardCount(String cacheKey, Long awardCount);

    Long queryStrategyIdByActivityId(Long activityId);

    StrategyAwardEntity queryStrategyAwardEntity(Long strategyId, Integer awardId);

    Integer queryTodayUserRaffleCount(String userId, Long strategyId);

  Integer queryActivityAccountTotalUseCount(String userId, Long strategyId);

  Map<String, Integer> queryAwardRuleLockCount(String[] treeIds);

  List<RuleWeightVO> queryAwardRuleWeight(Long strategyId);

    boolean substractionAwardStock(Long strategyId, Long awardId, String cacheKey);

    List<String> claimAwardStockDirtyKeys(
        int maxClaimCount,
        String token,
        long deadlineTimeMillis);

    StrategyAwardStockTaskStatsVO queryAwardStockTaskStats();

    void syncRedisAwardStock(List<String> dirtyKeys);

    long ackAwardStockDirtyKeys(String token, List<String> dirtyKeys);

    long recoverExpiredAwardStockDirtyKeys(long currentTimeMillis, int maxRecoverCount);

    long rescheduleAwardStockDirtyKeys(
        String token,
        List<String> dirtyKeys,
        long retryAtMillis);

    List<String> renewAwardStockDirtyKeyLeases(
        String token,
        List<String> dirtyKeys,
        long newDeadlineMillis);

    long incrementAwardStockRetryCount(String token, String dirtyKey);

    long deadLetterAwardStockDirtyKey(
        String token,
        String dirtyKey,
        String reason,
        long deadTimeMillis);

    long replayDeadAwardStockDirtyKey(String dirtyKey);
}
