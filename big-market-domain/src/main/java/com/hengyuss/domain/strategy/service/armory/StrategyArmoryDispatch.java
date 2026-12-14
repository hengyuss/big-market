package com.hengyuss.domain.strategy.service.armory;

import com.hengyuss.domain.strategy.model.entity.StrategyAwardEntity;
import com.hengyuss.domain.strategy.model.entity.StrategyEntity;
import com.hengyuss.domain.strategy.model.entity.StrategyRuleEntity;
import com.hengyuss.domain.strategy.repository.IStrategyRepository;
import com.hengyuss.types.common.Constants;
import com.hengyuss.types.enums.ResponseCode;
import com.hengyuss.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.util.*;

@Slf4j
@Service
public class StrategyArmoryDispatch implements IStrategyArmory, IStrategyDispatch {


    @Resource
    private IStrategyRepository repository;

    @Override
    public boolean assembleLotteryStrategy(Long strategyId) {
        // 装配是静态策略配置的显式刷新入口。先失效本地缓存，避免继续使用旧配置。
        repository.clearStrategyConfigCache();

        List<StrategyAwardEntity> strategyAwardEntityList =
                repository.queryStrategyAwardListWithLatestStock(strategyId);
        assembleLotteryStrategy(String.valueOf(strategyId), strategyAwardEntityList);

        // 完成库存组装
        for (StrategyAwardEntity strategyAwardEntity : strategyAwardEntityList) {
            Integer awardCountSurplus = strategyAwardEntity.getAwardCountSurplus();
            Integer awardId = strategyAwardEntity.getAwardId();
            cacheStrategyAwardCount(strategyId, awardId, awardCountSurplus);
        }


        StrategyEntity strategyEntity = repository.queryStrategyEntityByStrategyId(strategyId);
        String ruleWeight = strategyEntity.getRuleWeight();
        if (Objects.isNull(ruleWeight)) return true;
        StrategyRuleEntity strategyRuleEntity = repository.queryStrategyStrategyRule(strategyId, ruleWeight);
        if (Objects.isNull(strategyRuleEntity)) {
            throw new AppException(ResponseCode.STRATEGY_RULE_WEIGHT_IS_NULL.getCode(), ResponseCode.STRATEGY_RULE_WEIGHT_IS_NULL.getInfo());
        }

        Map<String, List<Integer>> ruleWeightValues = strategyRuleEntity.getRuleWeightValues();
        for (String ruleKey : ruleWeightValues.keySet()) {
            List<Integer> ruleValues = ruleWeightValues.get(ruleKey);
            ArrayList<StrategyAwardEntity> strategyAwardEntityClone = new ArrayList<>(strategyAwardEntityList);
            strategyAwardEntityClone.removeIf(entity -> !ruleValues.contains(entity.getAwardId()));
            assembleLotteryStrategy(String.valueOf(strategyId).concat("_").concat(ruleKey), strategyAwardEntityClone);
        }
        return true;
    }

    @Override
    public boolean assembleLotteryStrategyByActivityId(Long activityId) {
        Long strategyId = repository.queryStrategyIdByActivityId(activityId);
        return assembleLotteryStrategy(strategyId);
    }

    private void cacheStrategyAwardCount(Long strategyId, Integer awardId, Integer awardCountSurplus) {
        String cacheKey = Constants.RedisKey.STRATEGY_AWARD_COUNT_KEY + strategyId + Constants.UNDERLINE + awardId;
        repository.cacheStrategyAwardCount(cacheKey, awardCountSurplus.longValue());
    }

    public void assembleLotteryStrategy(String key, List<StrategyAwardEntity> strategyAwardEntityList) {

        Optional<BigDecimal> minAwardRate = strategyAwardEntityList.stream()
                .map(StrategyAwardEntity::getAwardRate)
                .min(BigDecimal::compareTo);

        BigDecimal totalAwardRate = strategyAwardEntityList.stream()
                .map(StrategyAwardEntity::getAwardRate)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal rateRange = totalAwardRate.divide(minAwardRate.get(), BigDecimal.ROUND_CEILING);
        ArrayList<Integer> strategyAwardSearchTables = new ArrayList<>(rateRange.intValue());
        for (StrategyAwardEntity strategyAwardEntity : strategyAwardEntityList) {
            BigDecimal awardRate = strategyAwardEntity.getAwardRate();
            Integer awardId = strategyAwardEntity.getAwardId();
            for (int i = 0; i < awardRate.multiply(rateRange).setScale(0, RoundingMode.CEILING).intValue(); i++) {
                strategyAwardSearchTables.add(awardId);
            }
        }
        Collections.shuffle(strategyAwardSearchTables);

        Map<Integer, Integer> strategyAwardSearchMap = new HashMap<>();

        for (int i = 0; i < strategyAwardSearchTables.size(); i++) {
            strategyAwardSearchMap.put(i, strategyAwardSearchTables.get(i));
        }

        repository.storeStrategyAwardSearchRateTables(key, strategyAwardSearchTables.size(), strategyAwardSearchMap);
    }


    @Override
    public Integer getRandomAwardId(Long strategyId) {
        Integer rateRange = repository.getRateRange(strategyId);
        Integer awardId = repository.getStrategyAwardAssemble(String.valueOf(strategyId), new SecureRandom().nextInt(rateRange));
        return awardId;
    }

    @Override
    public Integer getRandomAwardId(Long strategyId, String ruleWeightValue) {
        String key = String.valueOf(strategyId).concat("_").concat(ruleWeightValue);
        Integer rateRange = repository.getRateRange(key);
        Integer awardId = repository.getStrategyAwardAssemble(key, new SecureRandom().nextInt(rateRange));
        return awardId;
    }

    @Override
    public boolean substractionAwardStock(Long strategyId, Long awardId) {
        String cacheKey = Constants.RedisKey.STRATEGY_AWARD_COUNT_KEY + strategyId + Constants.UNDERLINE + awardId;
        return repository.substractionAwardStock(strategyId, awardId, cacheKey);
    }


}
