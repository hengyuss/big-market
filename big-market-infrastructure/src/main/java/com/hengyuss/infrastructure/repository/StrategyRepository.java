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
import java.util.HashMap;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RBlockingQueue;
import org.redisson.api.RDelayedQueue;
import org.redisson.api.RQueue;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Repository;

import javax.annotation.Resource;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Repository
@Slf4j
public class StrategyRepository implements IStrategyRepository {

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

        List<StrategyAwardPO> strategyAwardPOS = strategyAwardDao.queryStrategyListByStrategyId(strategyId);

        List<StrategyAwardEntity> strategyAwardEntities = strategyAwardPOS.stream().map(po ->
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

        redisService.setValue(cacheKey, strategyAwardEntities);
        return strategyAwardEntities;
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
        StrategyAwardPO po = new StrategyAwardPO();
        po.setStrategyId(strategyId);
        po.setAwardId(awardId);
        String ruleModels = strategyAwardDao.queryStrategyRuleModels(po);
        return StrategyRuleModelVo.builder().ruleModels(ruleModels).build();
    }

    @Override
    public RuleTreeVO queryRuleTreeVOByTreeId(String treeId) {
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

        Map<String, RuleTreeNodeVO> ruleTreeNodeMap = ruleTreeNodePOList.stream()
                .map(po -> {
                    RuleTreeNodeVO vo = RuleTreeNodeVO.builder().build();
                    BeanUtils.copyProperties(po, vo);
                    vo.setTreeNodeLineVoList(ruleTreeNodeLineMap.get(vo.getRuleKey()));
                    return vo;
                }).collect(Collectors.toMap(vo -> vo.getRuleKey(), vo -> vo));


        RuleTreeVO ruleTreeVO = RuleTreeVO.builder().build();
        BeanUtils.copyProperties(ruleTreePO, ruleTreeVO);
        ruleTreeVO.setTreeNodeMap(ruleTreeNodeMap);
        ruleTreeVO.setTreeRootRuleNode(ruleTreePO.getTreeRootRuleKey());

        return ruleTreeVO;
    }

    @Override
    public void cacheStrategyAwardCount(String cacheKey, Long awardCount) {
        if (redisService.isExists(cacheKey)) {
            return;
        }
        redisService.setAtomicLong(cacheKey, awardCount);
    }

    @Override
    public Boolean substractionAwardStock(String cacheKey) {
        long surplus = redisService.decr(cacheKey);
        if (surplus < 0) {
            redisService.setValue(cacheKey, 0);
            return false;
        }
        String lockKey = cacheKey + Constants.UNDERLINE + surplus;
        Boolean lock = redisService.setNX(lockKey);
        if (!lock) {
            log.info("商品加锁失败{}", lock);
        }
        return lock;
    }

    @Override
    public void awardStockConsumeSendQueue(StrategyAwardStockKeyVO strategyAwardStockKeyVO) {
        String queueCacheKey = Constants.RedisKey.STRATEGY_AWARD_STOCK_QUEUE_KEY;
        RBlockingQueue<Object> blockingQueue = redisService.getBlockingQueue(queueCacheKey);
        RDelayedQueue<Object> delayedQueue = redisService.getDelayedQueue(blockingQueue);
        delayedQueue.offer(strategyAwardStockKeyVO, 3L, TimeUnit.SECONDS);
    }

    @Override
    public StrategyAwardStockKeyVO takeStockKeyVOFromQueue() {
        RBlockingQueue<StrategyAwardStockKeyVO> blockingQueue = redisService.getBlockingQueue(Constants.RedisKey.STRATEGY_AWARD_STOCK_QUEUE_KEY);
        return blockingQueue.poll();
    }

    @Override
    public void updateStrategyAwardStock(Long strategyId, Integer awardId) {
        StrategyAwardEntity entity = new StrategyAwardEntity();
        entity.setAwardId(awardId);
        entity.setStrategyId(strategyId);
        strategyAwardDao.updateStrategyAwardStock(entity);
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


}
