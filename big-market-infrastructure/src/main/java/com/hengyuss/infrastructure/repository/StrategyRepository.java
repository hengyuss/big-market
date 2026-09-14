package com.hengyuss.infrastructure.repository;

import com.hengyuss.domain.strategy.model.entity.StrategyAwardEntity;
import com.hengyuss.domain.strategy.repository.IStrategyRepository;
import com.hengyuss.infrastructure.dao.IStrategyAwardDao;
import com.hengyuss.infrastructure.dao.po.StrategyAwardPO;
import com.hengyuss.infrastructure.redis.IRedisService;
import com.hengyuss.types.common.Constants;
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
    private IRedisService redisService;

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
    public void storeStrategyAwardSearchRateTables(Long strategyId, Integer rateRange, Map<Integer, Integer> strategyAwardSearchMap) {
        redisService.setValue(Constants.RedisKey.STRATEGY_RATE_RANGE_KEY + strategyId, rateRange.intValue());
        Map<Object, Object> cacheRateTable = redisService.getMap(Constants.RedisKey.STRATEGY_RATE_TABLE_KEY + strategyId);
        cacheRateTable.putAll(strategyAwardSearchMap);
    }

    @Override
    public Integer getRateRange(Long strategyId) {
        return redisService.getValue(Constants.RedisKey.STRATEGY_RATE_RANGE_KEY + strategyId);
    }

    @Override
    public Integer getStrategyAwardAssemble(Long strategyId, int rateRange) {
        Integer awardId = redisService.getFromMap(Constants.RedisKey.STRATEGY_RATE_TABLE_KEY + strategyId, rateRange);
        return awardId;
    }
}
