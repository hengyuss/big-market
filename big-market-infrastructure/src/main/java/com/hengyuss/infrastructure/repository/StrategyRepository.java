package com.hengyuss.infrastructure.repository;

import com.hengyuss.domain.strategy.model.entity.StrategyAwardEntity;
import com.hengyuss.domain.strategy.model.entity.StrategyEntity;
import com.hengyuss.domain.strategy.model.entity.StrategyRuleEntity;
import com.hengyuss.domain.strategy.model.vo.RuleTreeNodeLineVO;
import com.hengyuss.domain.strategy.model.vo.RuleTreeNodeVO;
import com.hengyuss.domain.strategy.model.vo.RuleTreeVO;
import com.hengyuss.domain.strategy.model.vo.StrategyRuleModelVo;
import com.hengyuss.domain.strategy.repository.IStrategyRepository;
import com.hengyuss.infrastructure.dao.*;
import com.hengyuss.infrastructure.dao.po.*;
import com.hengyuss.infrastructure.redis.IRedisService;
import com.hengyuss.types.common.Constants;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Repository;

import javax.annotation.Resource;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Repository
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

    @Override
    public List<StrategyAwardEntity> queryStrategyAwardList(Long strategyId) {
        String cacheKey = Constants.RedisKey.STRATEGY_AWARD_KEY + strategyId.toString();
        List<StrategyAwardEntity> strategyAwardEntityList = redisService.getValue(cacheKey);
        if (Objects.nonNull(strategyAwardEntityList) && !strategyAwardEntityList.isEmpty())
            return strategyAwardEntityList;

        List<StrategyAwardPO> strategyAwardPOS = strategyAwardDao.queryStrategyListByStrategyId(strategyId);

        List<StrategyAwardEntity> strategyAwardEntities = strategyAwardPOS.stream().map(po ->
                StrategyAwardEntity.builder()
                        .strategyId(po.getStrategyId())
                        .awardId(po.getAwardId())
                        .awardCount(po.getAwardCount())
                        .awardCountSurplus(po.getAwardCountSurplus())
                        .awardRate(po.getAwardRate())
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
        if (null == ruleTreePO){
            throw new RuntimeException(String.format("存在抽奖规则 key [%s], 但是未在 rule_tree rule_tree_node rule_tree_node_line 中配置", treeId));
        }
        List<RuleTreeNodePO> ruleTreeNodePOList = ruleTreeNodeDao.queryRuleNodeByTreeId(treeId);
        List<RuleTreeNodeLinePO> ruleTreeNodeLinePOList = ruleTreeNodeLineDao.queryRuleNodeLineByTreeId(treeId);

        Map<String, List<RuleTreeNodeLineVO>> ruleTreeNodeLineMap = ruleTreeNodeLinePOList.stream()
                .map(po -> {
                    RuleTreeNodeLineVO vo = RuleTreeNodeLineVO.builder().build();
                    BeanUtils.copyProperties(po, vo);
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

        return ruleTreeVO;
    }
}
