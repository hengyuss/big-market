package com.hengyuss.domain.strategy.service.armory;

import com.hengyuss.domain.strategy.model.entity.StrategyAwardEntity;
import com.hengyuss.domain.strategy.repository.IStrategyRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.util.*;

@Slf4j
@Service
public class StrategyArmory implements IStrategyArmory{


    @Resource
    private IStrategyRepository repository;

    @Override
    public void assembleLotteryStrategy(Long strategyId) {
        List<StrategyAwardEntity> strategyAwardEntityList = repository.queryStrategyAwardList(strategyId);

        Optional<BigDecimal> minAwardRate = strategyAwardEntityList.stream()
                .map(StrategyAwardEntity::getAwardRate)
                .min(BigDecimal::compareTo);

        BigDecimal totalAwardRate = strategyAwardEntityList.stream()
                .map(StrategyAwardEntity::getAwardRate)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal rateRange = totalAwardRate.divide(minAwardRate.get(), BigDecimal.ROUND_CEILING);
        ArrayList<Integer> strategyAwardSearchTables = new ArrayList<>(rateRange.intValue());
        for (StrategyAwardEntity strategyAwardEntity : strategyAwardEntityList){
            BigDecimal awardRate = strategyAwardEntity.getAwardRate();
            Integer awardId = strategyAwardEntity.getAwardId();
            for (int i = 0; i < awardRate.multiply(rateRange).setScale(0, RoundingMode.CEILING).intValue(); i++){
                strategyAwardSearchTables.add(awardId);
            }
        }
        Collections.shuffle(strategyAwardSearchTables);

        Map<Integer, Integer> strategyAwardSearchMap = new HashMap<>();

        for(int i = 0; i < strategyAwardSearchTables.size(); i++){
            strategyAwardSearchMap.put(i, strategyAwardSearchTables.get(i));
        }

        repository.storeStrategyAwardSearchRateTables(strategyId, strategyAwardSearchTables.size(), strategyAwardSearchMap);
    }

    @Override
    public Integer getRandomAwardId(Long strategyId) {
        Integer rateRange = repository.getRateRange(strategyId);
        Integer awardId = repository.getStrategyAwardAssemble(strategyId, new SecureRandom().nextInt(rateRange));
        return awardId;
    }
}
