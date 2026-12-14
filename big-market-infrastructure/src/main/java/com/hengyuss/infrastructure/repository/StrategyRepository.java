package com.hengyuss.infrastructure.repository;

import com.hengyuss.domain.strategy.model.entity.StrategyAwardEntity;
import com.hengyuss.domain.strategy.model.entity.StrategyEntity;
import com.hengyuss.domain.strategy.model.entity.StrategyRuleEntity;
import com.hengyuss.domain.strategy.model.vo.*;
import com.hengyuss.domain.strategy.repository.IStrategyRepository;
import com.hengyuss.domain.strategy.service.rule.chain.factory.DefaultLogicChainFactory;
import com.hengyuss.infrastructure.dao.*;
import com.hengyuss.infrastructure.dao.po.*;
import com.hengyuss.infrastructure.redis.IRedisService;
import com.hengyuss.types.common.Constants;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import javax.annotation.Resource;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.stream.Collectors;

@Repository
@Slf4j
public class StrategyRepository implements IStrategyRepository {

    /**
     * 静态策略配置只读缓存。动态库存、用户账户、订单和任务不能放入这些缓存。
     */
    private final ConcurrentMap<Long, StrategyEntity> strategyEntityCache =
            new ConcurrentHashMap<>();
    private final ConcurrentMap<StrategyAwardRuleKey, StrategyRuleModelVo> strategyRuleModelCache =
            new ConcurrentHashMap<>();
    private final ConcurrentMap<String, RuleTreeVO> ruleTreeCache =
            new ConcurrentHashMap<>();

    @Value("${app.config.strategy-config-local-cache-enabled:false}")
    private boolean strategyConfigLocalCacheEnabled;

    @Resource
    private IStrategyAwardDao strategyAwardDao;

    @Resource
    private IStrategyDao strategyDao;

    @Resource
    private IRedisService redisService;

    @Resource
    private IStrategyRuleDao strategyRuleDao;

    @Resource
    private IRuleTreeDao ruleTreeDao;

    @Resource
    private IRuleTreeNodeDao ruleTreeNodeDao;

    @Resource
    private IRuleTreeNodeLineDao ruleTreeNodeLineDao;

    @Resource
    private IRaffleActivityDao raffleActivityDao;

    @Resource
    private IRaffleActivityAccountDayDao raffleActivityAccountDayDao;

    @Resource
    private IRaffleActivityAccountDao raffleActivityAccountDao;

    @Override
    public List<StrategyAwardEntity> queryStrategyAwardList(Long strategyId) {
        String cacheKey = Constants.RedisKey.STRATEGY_AWARD_LIST_KEY + strategyId.toString();
        List<StrategyAwardEntity> strategyAwardEntityList = redisService.getValue(cacheKey);
        if (Objects.nonNull(strategyAwardEntityList)
                && !strategyAwardEntityList.isEmpty()
                && strategyAwardEntityList.stream().allMatch(award -> Objects.nonNull(award.getSort())))
            return strategyAwardEntityList;

        List<StrategyAwardEntity> strategyAwardEntities =
                queryStrategyAwardListWithLatestStock(strategyId);

        redisService.setValue(cacheKey, strategyAwardEntities);
        return strategyAwardEntities;
    }

    @Override
    public List<StrategyAwardEntity> queryStrategyAwardListWithLatestStock(Long strategyId) {
        List<StrategyAwardPO> strategyAwardPOS =
                strategyAwardDao.queryStrategyListByStrategyId(strategyId);

        return strategyAwardPOS.stream().map(po ->
                StrategyAwardEntity.builder()
                        .strategyId(po.getStrategyId())
                        .awardId(po.getAwardId())
                        .awardCount(po.getAwardCount())
                        .awardCountSurplus(po.getAwardCountSurplus())
                        .awardRate(po.getAwardRate())
                        .awardTitle(po.getAwardTitle())
                        .awardSubtitle(po.getAwardSubtitle())
                        .ruleModels(po.getRuleModels())
                        .sort(po.getSort())
                        .build()
        ).collect(Collectors.toList());
    }

    @Override
    public void storeStrategyAwardSearchRateTables(String key, Integer rateRange, Map<Integer, Integer> strategyAwardSearchMap) {
        redisService.setValue(Constants.RedisKey.STRATEGY_RATE_RANGE_KEY + key, rateRange.intValue());
        Map<Object, Object> cacheRateTable = redisService.getMap(Constants.RedisKey.STRATEGY_RATE_TABLE_KEY + key);
        cacheRateTable.putAll(strategyAwardSearchMap);
    }

    @Override
    public Integer getRateRange(Long strategyId) {
        return getRateRange(String.valueOf(strategyId));
    }

    @Override
    public Integer getRateRange(String key) {
        return redisService.getValue(Constants.RedisKey.STRATEGY_RATE_RANGE_KEY + key);
    }

    @Override
    public Integer getStrategyAwardAssemble(String key, int rateRange) {
        Integer awardId = redisService.getFromMap(Constants.RedisKey.STRATEGY_RATE_TABLE_KEY + key, rateRange);
        return awardId;
    }

    @Override
    public StrategyEntity queryStrategyEntityByStrategyId(Long strategyId) {
        if (strategyConfigLocalCacheEnabled) {
            return strategyEntityCache.computeIfAbsent(
                    strategyId, this::loadStrategyEntityByStrategyId);
        }
        return loadStrategyEntityByStrategyId(strategyId);
    }

    private StrategyEntity loadStrategyEntityByStrategyId(Long strategyId) {
        StrategyPO strategyPO = strategyDao.queryByStrategyId(strategyId);
        return StrategyEntity.builder()
                .strategyId(strategyPO.getStrategyId())
                .strategyDesc(strategyPO.getStrategyDesc())
                .ruleModels(strategyPO.getRuleModels())
                .build();
    }

    @Override
    public StrategyRuleEntity queryStrategyStrategyRule(Long strategyId, String ruleModel) {
        StrategyRulePO po = strategyRuleDao.queryByStrategyIdAndRuleModel(strategyId, ruleModel);
        return StrategyRuleEntity.builder()
                .strategyId(po.getStrategyId())
                .awardId(po.getAwardId())
                .ruleType(po.getRuleType())
                .ruleModel(po.getRuleModel())
                .ruleValue(po.getRuleValue())
                .ruleDesc(po.getRuleDesc())
                .build();
    }

    @Override
    public String queryStrategyRuleValue(Long strategyId, Integer awardId, String ruleModel) {
        return strategyRuleDao.queryStrategyRuleValue(strategyId, awardId, ruleModel);
    }

    @Override
    public StrategyRuleModelVo queryStrategyStrategyRuleModelVo(Long strategyId, Integer awardId) {
        if (strategyConfigLocalCacheEnabled) {
            StrategyAwardRuleKey cacheKey = new StrategyAwardRuleKey(strategyId, awardId);
            return strategyRuleModelCache.computeIfAbsent(
                    cacheKey,
                    key -> loadStrategyStrategyRuleModelVo(key.strategyId, key.awardId));
        }
        return loadStrategyStrategyRuleModelVo(strategyId, awardId);
    }

    private StrategyRuleModelVo loadStrategyStrategyRuleModelVo(Long strategyId, Integer awardId) {
        StrategyAwardPO po = new StrategyAwardPO();
        po.setStrategyId(strategyId);
        po.setAwardId(awardId);
        String ruleModels = strategyAwardDao.queryStrategyRuleModels(po);
        return StrategyRuleModelVo.builder().ruleModels(ruleModels).build();
    }

    @Override
    public RuleTreeVO queryRuleTreeVOByTreeId(String treeId) {
        if (strategyConfigLocalCacheEnabled) {
            return ruleTreeCache.computeIfAbsent(treeId, this::loadRuleTreeVOByTreeId);
        }
        return loadRuleTreeVOByTreeId(treeId);
    }

    private RuleTreeVO loadRuleTreeVOByTreeId(String treeId) {
        RuleTreePO ruleTreePO = ruleTreeDao.queryRuleTreeByTreeId(treeId);
        if (null == ruleTreePO) {
            throw new RuntimeException(String.format("存在抽奖规则 key [%s], 但是未在 rule_tree rule_tree_node rule_tree_node_line 中配置", treeId));
        }
        List<RuleTreeNodePO> ruleTreeNodePOList = ruleTreeNodeDao.queryRuleNodeByTreeId(treeId);
        List<RuleTreeNodeLinePO> ruleTreeNodeLinePOList = ruleTreeNodeLineDao.queryRuleNodeLineByTreeId(treeId);

        Map<String, List<RuleTreeNodeLineVO>> ruleTreeNodeLineMap = ruleTreeNodeLinePOList.stream()
                .map(po -> {
                    RuleTreeNodeLineVO vo = RuleTreeNodeLineVO.builder().build();
                    BeanUtils.copyProperties(po, vo);
                    vo.setRuleLimitType(RuleLimitTypeVO.valueOf(po.getRuleLimitType()));
                    vo.setRuleLimitValue(RuleLogicCheckTypeVO.valueOf(po.getRuleLimitValue()));
                    return vo;
                }).collect(Collectors.groupingBy(RuleTreeNodeLineVO::getRuleNodeFrom));

        ruleTreeNodeLineMap.replaceAll((ruleKey, lines) ->
                Collections.unmodifiableList(new ArrayList<>(lines)));

        Map<String, RuleTreeNodeVO> ruleTreeNodeMap = ruleTreeNodePOList.stream()
                .map(po -> {
                    RuleTreeNodeVO vo = RuleTreeNodeVO.builder().build();
                    BeanUtils.copyProperties(po, vo);
                    vo.setTreeNodeLineVoList(ruleTreeNodeLineMap.get(vo.getRuleKey()));
                    return vo;
                }).collect(Collectors.toMap(vo -> vo.getRuleKey(), vo -> vo));


        RuleTreeVO ruleTreeVO = RuleTreeVO.builder().build();
        BeanUtils.copyProperties(ruleTreePO, ruleTreeVO);
        // 缓存值会被并发请求共享，发布前冻结集合，避免请求之间互相修改。
        ruleTreeVO.setTreeNodeMap(Collections.unmodifiableMap(new HashMap<>(ruleTreeNodeMap)));
        ruleTreeVO.setTreeRootRuleNode(ruleTreePO.getTreeRootRuleKey());

        return ruleTreeVO;
    }

    @Override
    public void clearStrategyConfigCache() {
        strategyEntityCache.clear();
        strategyRuleModelCache.clear();
        ruleTreeCache.clear();
        log.debug("已清理本地静态策略配置缓存");
    }

    @Override
    public void cacheStrategyAwardCount(String cacheKey, Long awardCount) {
        if (redisService.isExists(cacheKey)) {
            return;
        }
        redisService.setAtomicLong(cacheKey, awardCount);
    }

    /** Java 8 兼容的不可变组合键。 */
    private static final class StrategyAwardRuleKey {
        private final Long strategyId;
        private final Integer awardId;

        private StrategyAwardRuleKey(Long strategyId, Integer awardId) {
            this.strategyId = strategyId;
            this.awardId = awardId;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof StrategyAwardRuleKey)) return false;
            StrategyAwardRuleKey that = (StrategyAwardRuleKey) obj;
            return Objects.equals(strategyId, that.strategyId)
                    && Objects.equals(awardId, that.awardId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(strategyId, awardId);
        }
    }

    @Override
    public Long queryStrategyIdByActivityId(Long activityId) {
        return raffleActivityDao.queryStrategyIdByActivityId(activityId);
    }

    @Override
    public StrategyAwardEntity queryStrategyAwardEntity(Long strategyId, Integer awardId) {

        // 优先从缓存获取
        String cacheKey = Constants.RedisKey.STRATEGY_AWARD_KEY + strategyId + Constants.UNDERLINE + awardId;
        StrategyAwardEntity strategyAwardEntity = redisService.getValue(cacheKey);
        if (null != strategyAwardEntity) return strategyAwardEntity;
        // 查询数据
        StrategyAwardPO strategyAwardReq = new StrategyAwardPO();
        strategyAwardReq.setStrategyId(strategyId);
        strategyAwardReq.setAwardId(awardId);
        StrategyAwardPO strategyAwardRes = strategyAwardDao.queryStrategyAward(strategyAwardReq);
        // 转换数据
        strategyAwardEntity = StrategyAwardEntity.builder()
                .strategyId(strategyAwardRes.getStrategyId())
                .awardId(strategyAwardRes.getAwardId())
                .awardTitle(strategyAwardRes.getAwardTitle())
                .awardSubtitle(strategyAwardRes.getAwardSubtitle())
                .awardCount(strategyAwardRes.getAwardCount())
                .awardCountSurplus(strategyAwardRes.getAwardCountSurplus())
                .awardRate(strategyAwardRes.getAwardRate())
                .sort(strategyAwardRes.getSort())
                .build();
        // 缓存结果
        redisService.setValue(cacheKey, strategyAwardEntity);
        // 返回数据
        return strategyAwardEntity;    }

    @Override
    public Integer queryTodayUserRaffleCount(String userId, Long strategyId) {
        // 活动ID
        Long activityId = raffleActivityDao.queryActivityIdByStrategyId(strategyId);
        // 封装参数
        RaffleActivityAccountDayPO raffleActivityAccountDayReq = new RaffleActivityAccountDayPO();
        raffleActivityAccountDayReq.setUserId(userId);
        raffleActivityAccountDayReq.setActivityId(activityId);
        raffleActivityAccountDayReq.setDay(raffleActivityAccountDayReq.currentDay());
        RaffleActivityAccountDayPO raffleActivityAccountDay = raffleActivityAccountDayDao.queryActivityAccountDayByUserId(raffleActivityAccountDayReq);
        if (null == raffleActivityAccountDay) return 0;
        // 总次数 - 剩余的，等于今日参与的
        return raffleActivityAccountDay.getDayCount() - raffleActivityAccountDay.getDayCountSurplus();
    }

  @Override
  public Integer queryActivityAccountTotalUseCount(String userId, Long strategyId) {
    Long activityId = raffleActivityDao.queryActivityIdByStrategyId(strategyId);
    RaffleActivityAccountPO raffleActivityAccountPO = raffleActivityAccountDao.queryActivityAccountByUserId(
        RaffleActivityAccountPO.builder()
            .userId(userId)
            .activityId(activityId)
            .build());

    return raffleActivityAccountPO.getTotalCount() - raffleActivityAccountPO.getTotalCountSurplus();
  }

  @Override
  public Map<String, Integer> queryAwardRuleLockCount(String[] treeIds) {
    if (null == treeIds || treeIds.length == 0) return new HashMap<>();
    List<RuleTreeNodePO> ruleTreeNodes = ruleTreeNodeDao.queryRuleLocks(treeIds);
    Map<String, Integer> resultMap = new HashMap<>();
    for (RuleTreeNodePO node : ruleTreeNodes) {
      String treeId = node.getTreeId();
      Integer ruleValue = Integer.valueOf(node.getRuleValue());
      resultMap.put(treeId, ruleValue);
    }
    return resultMap;
  }

  @Override
  public List<RuleWeightVO> queryAwardRuleWeight(Long strategyId) {
    // 优先从缓存获取
    String cacheKey = Constants.RedisKey.STRATEGY_RULE_WEIGHT_KEY + strategyId;
    List<RuleWeightVO> ruleWeightVOS = redisService.getValue(cacheKey);
    if (null != ruleWeightVOS) return ruleWeightVOS;

    ruleWeightVOS = new ArrayList<>();
    // 1. 查询权重规则配置
    StrategyRulePO strategyRuleReq = new StrategyRulePO();
    strategyRuleReq.setStrategyId(strategyId);
    strategyRuleReq.setRuleModel(DefaultLogicChainFactory.LogicModel.RULE_WEIGHT.getCode());
    String ruleValue = strategyRuleDao.queryStrategyRuleValueByPO(strategyRuleReq);
    // 2. 借助实体对象转换规则
    StrategyRuleEntity strategyRuleEntity = new StrategyRuleEntity();
    strategyRuleEntity.setRuleModel(DefaultLogicChainFactory.LogicModel.RULE_WEIGHT.getCode());
    strategyRuleEntity.setRuleValue(ruleValue);
    Map<String, List<Integer>> ruleWeightValues = strategyRuleEntity.getRuleWeightValues();
    // 3. 遍历规则组装奖品配置
    Set<String> ruleWeightKeys = ruleWeightValues.keySet();
    for (String ruleWeightKey : ruleWeightKeys) {
      List<Integer> awardIds = ruleWeightValues.get(ruleWeightKey);
      List<RuleWeightVO.Award> awardList = new ArrayList<>();
      // 也可以修改为一次从数据库查询
      for (Integer awardId : awardIds) {
        StrategyAwardPO strategyAwardReq = new StrategyAwardPO();
        strategyAwardReq.setStrategyId(strategyId);
        strategyAwardReq.setAwardId(awardId);
        StrategyAwardPO strategyAward = strategyAwardDao.queryStrategyAward(strategyAwardReq);
        awardList.add(RuleWeightVO.Award.builder()
            .awardId(strategyAward.getAwardId())
            .awardTitle(strategyAward.getAwardTitle())
            .build());
      }

      ruleWeightVOS.add(RuleWeightVO.builder()
          .ruleValue(ruleValue)
          .weight(Integer.valueOf(ruleWeightKey.split(Constants.COLON)[0]))
          .awardIds(awardIds)
          .awardList(awardList)
          .build());
    }

    // 设置缓存 - 实际场景中，这类数据，可以在活动下架的时候统一清空缓存。
    redisService.setValue(cacheKey, ruleWeightVOS);

    return ruleWeightVOS;
  }

  @Override
  public boolean substractionAwardStock(Long strategyId, Long awardId, String cacheKey) {

    String dirtyMember = strategyId + Constants.UNDERLINE + awardId;
    long surplus = redisService.decrementAndMarkDirty(cacheKey,
        Constants.RedisKey.AWARD_COUNT_QUERY_DIRTY_KEY, dirtyMember);
    return surplus >= 0;
  }

  @Override
  public List<String> claimAwardStockDirtyKeys(
      int maxClaimCount,
      String token,
      long deadlineTimeMillis) {
    return redisService.claimDirtyKeys(
        Constants.RedisKey.AWARD_COUNT_QUERY_DIRTY_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_PROCESSING_DEADLINE_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_DEAD_KEY,
        maxClaimCount,
        token,
        deadlineTimeMillis);
  }

  @Override
  public StrategyAwardStockTaskStatsVO queryAwardStockTaskStats() {
    List<Long> counts = redisService.queryDirtyTaskStats(
        Constants.RedisKey.AWARD_COUNT_QUERY_DIRTY_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_PROCESSING_DEADLINE_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_RETRY_COUNT_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_DEAD_KEY);

    return new StrategyAwardStockTaskStatsVO(
        counts.get(0),
        counts.get(1),
        counts.get(2),
        counts.get(3),
        counts.get(4));
  }

  @Override
  public void syncRedisAwardStock(List<String> dirtyKeys) {
    if (null == dirtyKeys || dirtyKeys.isEmpty()) return;

    List<StrategyAwardPO> poList = new ArrayList<>(dirtyKeys.size());
    for (String dirtyKey : dirtyKeys) {
      String[] keyParts = dirtyKey.split(Constants.UNDERLINE, 2);
      if (2 != keyParts.length) {
        throw new IllegalArgumentException("非法策略奖品库存脏 key: " + dirtyKey);
      }

      Long strategyId = Long.valueOf(keyParts[0]);
      Integer awardId = Integer.valueOf(keyParts[1]);
      String cacheKey = Constants.RedisKey.STRATEGY_AWARD_COUNT_KEY
          + strategyId + Constants.UNDERLINE + awardId;
      Long stock = redisService.getAtomicLongIfExists(cacheKey);
      if (null == stock) {
        throw new IllegalStateException("策略奖品库存 Redis Key 不存在: " + cacheKey);
      }
      if (stock < 0 || stock > Integer.MAX_VALUE) {
        throw new IllegalStateException("策略奖品库存值非法: " + cacheKey + "=" + stock);
      }

      StrategyAwardPO po = new StrategyAwardPO();
      po.setStrategyId(strategyId);
      po.setAwardId(awardId);
      po.setAwardCountSurplus(stock.intValue());
      poList.add(po);
    }

    int affectedRows = strategyAwardDao.syncRedisStock(poList);
    if (affectedRows != poList.size()) {
      throw new IllegalStateException(
          "策略奖品库存同步影响行数异常 expected:" + poList.size()
              + " actual:" + affectedRows);
    }
  }

  @Override
  public long ackAwardStockDirtyKeys(String token, List<String> dirtyKeys) {
    return redisService.ackDirtyKeys(
        Constants.RedisKey.AWARD_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_PROCESSING_DEADLINE_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_RETRY_COUNT_KEY,
        token,
        dirtyKeys);
  }

  @Override
  public long recoverExpiredAwardStockDirtyKeys(long currentTimeMillis, int maxRecoverCount) {
    return redisService.recoverExpiredDirtyKeys(
        Constants.RedisKey.AWARD_COUNT_QUERY_DIRTY_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_PROCESSING_DEADLINE_KEY,
        currentTimeMillis,
        maxRecoverCount);
  }

  @Override
  public long rescheduleAwardStockDirtyKeys(
      String token,
      List<String> dirtyKeys,
      long retryAtMillis) {
    return redisService.rescheduleDirtyKeys(
        Constants.RedisKey.AWARD_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_PROCESSING_DEADLINE_KEY,
        token,
        dirtyKeys,
        retryAtMillis);
  }

  @Override
  public List<String> renewAwardStockDirtyKeyLeases(
      String token,
      List<String> dirtyKeys,
      long newDeadlineMillis) {
    return redisService.renewDirtyKeyLeases(
        Constants.RedisKey.AWARD_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_PROCESSING_DEADLINE_KEY,
        token,
        dirtyKeys,
        newDeadlineMillis);
  }

  @Override
  public long incrementAwardStockRetryCount(String token, String dirtyKey) {
    return redisService.incrementRetryCountIfOwned(
        Constants.RedisKey.AWARD_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_RETRY_COUNT_KEY,
        token,
        dirtyKey);
  }

  @Override
  public long deadLetterAwardStockDirtyKey(
      String token,
      String dirtyKey,
      String reason,
      long deadTimeMillis) {
    return redisService.deadLetterDirtyKeyIfOwned(
        Constants.RedisKey.AWARD_COUNT_QUERY_DIRTY_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_PROCESSING_DEADLINE_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_DEAD_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_DEAD_REASON_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_DEAD_TIME_KEY,
        token,
        dirtyKey,
        reason,
        deadTimeMillis);
  }

  @Override
  public long replayDeadAwardStockDirtyKey(String dirtyKey) {
    return redisService.replayDeadDirtyKey(
        Constants.RedisKey.AWARD_COUNT_QUERY_DIRTY_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_PROCESSING_DEADLINE_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_RETRY_COUNT_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_DEAD_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_DEAD_REASON_KEY,
        Constants.RedisKey.AWARD_COUNT_QUERY_DEAD_TIME_KEY,
        dirtyKey);
  }


}
