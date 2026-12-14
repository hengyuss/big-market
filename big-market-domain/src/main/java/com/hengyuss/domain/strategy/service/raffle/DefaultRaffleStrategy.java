package com.hengyuss.domain.strategy.service.raffle;

import com.hengyuss.domain.strategy.model.entity.RaffleFactorEntity;
import com.hengyuss.domain.strategy.model.entity.RuleActionEntity;
import com.hengyuss.domain.strategy.model.entity.RuleMatterEntity;
import com.hengyuss.domain.strategy.model.entity.StrategyAwardEntity;
import com.hengyuss.domain.strategy.model.vo.RuleLogicCheckTypeVO;
import com.hengyuss.domain.strategy.model.vo.RuleTreeVO;
import com.hengyuss.domain.strategy.model.vo.RuleWeightVO;
import com.hengyuss.domain.strategy.model.vo.StrategyAwardStockTaskStatsVO;
import com.hengyuss.domain.strategy.model.vo.StrategyRuleModelVo;
import com.hengyuss.domain.strategy.repository.IStrategyRepository;
import com.hengyuss.domain.strategy.service.AbstractRaffleStrategy;
import com.hengyuss.domain.strategy.service.IRaffleAward;
import com.hengyuss.domain.strategy.service.IRaffleRule;
import com.hengyuss.domain.strategy.service.IRaffleStock;
import com.hengyuss.domain.strategy.service.armory.IStrategyDispatch;
import com.hengyuss.domain.strategy.service.rule.chain.ILogicChain;
import com.hengyuss.domain.strategy.service.rule.filter.ILogicFilter;
import com.hengyuss.domain.strategy.service.rule.chain.factory.DefaultLogicChainFactory;
import com.hengyuss.domain.strategy.service.rule.filter.factory.DefaultLogicFactory;
import com.hengyuss.domain.strategy.service.rule.tree.factory.DefaultTreeFactory;
import com.hengyuss.domain.strategy.service.rule.tree.factory.engine.IDecisionTreeEngine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.text.Format;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Service
public class DefaultRaffleStrategy extends AbstractRaffleStrategy implements IRaffleAward, IRaffleStock,
    IRaffleRule {

    @Resource
    private DefaultLogicFactory logicFactory;
    @Resource
    private DefaultTreeFactory treeFactory;

    public DefaultRaffleStrategy(IStrategyRepository repository, IStrategyDispatch strategyDispatch, DefaultLogicChainFactory logicChainFactory, DefaultTreeFactory treeFactory) {
        super(repository, strategyDispatch, logicChainFactory, treeFactory);
    }



    @Override
    protected DefaultLogicChainFactory.StrategyAwardVO raffleLogicChain(String userId, Long strategyId) {
        ILogicChain logicChain = logicChainFactory.openLogicChain(strategyId);
        return logicChain.logic(userId, strategyId);
    }

    @Override
    protected DefaultTreeFactory.StrategyAwardVO raffleRuleTree(String userId, Long strategyId, Integer awardId) {
        StrategyRuleModelVo ruleModelVo = repository.queryStrategyStrategyRuleModelVo(strategyId, awardId);
        RuleTreeVO ruleTreeVO = repository.queryRuleTreeVOByTreeId(ruleModelVo.getRuleModels());

        IDecisionTreeEngine decisionTreeEngine = treeFactory.openLogicTree(ruleTreeVO);
        DefaultTreeFactory.StrategyAwardVO strategyAwardVO = decisionTreeEngine.process(userId, strategyId, awardId);
        return strategyAwardVO;
    }

    @Override
    protected RuleActionEntity<RuleActionEntity.RaffleCenterEntity> doCheckRaffleCenterLogic(RaffleFactorEntity raffleFactorEntity, String... logics) {

        Map<String, ILogicFilter<RuleActionEntity.RaffleCenterEntity>> logicFilterMap = logicFactory.openLogicFilter();
        List<String> ruleList = Arrays.stream(logics).filter(s -> s.contains(DefaultLogicFactory.LogicModel.RULE_LOCK.getCode()))
                .collect(Collectors.toList());
        RuleActionEntity<RuleActionEntity.RaffleCenterEntity> ruleActionEntity = null;
        for (String ruleModel : ruleList) {
            ILogicFilter<RuleActionEntity.RaffleCenterEntity> logicFilter = logicFilterMap.get(ruleModel);
            RuleMatterEntity ruleMatterEntity = new RuleMatterEntity();
            ruleMatterEntity.setUserId(raffleFactorEntity.getUserId());
            ruleMatterEntity.setAwardId(raffleFactorEntity.getAwardId());
            ruleMatterEntity.setStrategyId(raffleFactorEntity.getStrategyId());
            ruleMatterEntity.setRuleModel(ruleModel);
            ruleActionEntity = logicFilter.filter(ruleMatterEntity);
            log.info("抽奖中规则过滤 userId: {} ruleModel: {} code: {} info: {}", raffleFactorEntity.getUserId(), ruleModel, ruleActionEntity.getCode(), ruleActionEntity.getInfo());
            if (!RuleLogicCheckTypeVO.ALLOW.getCode().equals(ruleActionEntity.getCode())) return ruleActionEntity;
        }
        return ruleActionEntity;
    }

  @Override
  public List<String> claimDirtyKeys(int maxClaimCount, String token, long deadlineTimeMillis) {
    return repository.claimAwardStockDirtyKeys(maxClaimCount, token, deadlineTimeMillis);
  }

  @Override
  public StrategyAwardStockTaskStatsVO queryTaskStats() {
    return repository.queryAwardStockTaskStats();
  }

  @Override
  public void syncRedisStock(List<String> dirtyKeys) {
    repository.syncRedisAwardStock(dirtyKeys);
  }

  @Override
  public long ackDirtyKeys(String token, List<String> dirtyKeys) {
    return repository.ackAwardStockDirtyKeys(token, dirtyKeys);
  }

  @Override
  public long recoverExpiredDirtyKeys(long currentTimeMillis, int recoverBatchSize) {
    return repository.recoverExpiredAwardStockDirtyKeys(currentTimeMillis, recoverBatchSize);
  }

  @Override
  public long rescheduleDirtyKeys(String token, List<String> dirtyKeys, long retryAtMillis) {
    return repository.rescheduleAwardStockDirtyKeys(token, dirtyKeys, retryAtMillis);
  }

  @Override
  public List<String> renewDirtyKeyLeases(
      String token,
      List<String> dirtyKeys,
      long newDeadlineMillis) {
    return repository.renewAwardStockDirtyKeyLeases(token, dirtyKeys, newDeadlineMillis);
  }

  @Override
  public long incrementRetryCount(String token, String dirtyKey) {
    return repository.incrementAwardStockRetryCount(token, dirtyKey);
  }

  @Override
  public long deadLetterDirtyKey(
      String token,
      String dirtyKey,
      String reason,
      long deadTimeMillis) {
    return repository.deadLetterAwardStockDirtyKey(
        token,
        dirtyKey,
        reason,
        deadTimeMillis);
  }

  @Override
  public long replayDeadDirtyKey(String dirtyKey) {
    return repository.replayDeadAwardStockDirtyKey(dirtyKey);
  }

  @Override
    public List<StrategyAwardEntity> queryRaffleStrategyAwardList(Long strategyId) {
        return repository.queryStrategyAwardList(strategyId);
    }

  @Override
  public List<StrategyAwardEntity> queryRaffleStrategyAwardListByActivityId(Long activityId) {
    Long strategyId = repository.queryStrategyIdByActivityId(activityId);
    return queryRaffleStrategyAwardList(strategyId);
  }

  @Override
  public Map<String, Integer> queryAwardRuleLockCount(String[] treeIds) {
    return repository.queryAwardRuleLockCount(treeIds);
  }

  @Override
  public List<RuleWeightVO> queryAwardRuleWeight(Long strategyId) {
    return repository.queryAwardRuleWeight(strategyId);
  }

  @Override
  public List<RuleWeightVO> queryAwardRuleWeightByActivityId(Long activityId) {
    Long strategyId = repository.queryStrategyIdByActivityId(activityId);
    return queryAwardRuleWeight(strategyId);
  }

}
