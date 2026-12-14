package com.hengyuss.test.domain.strategy;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hengyuss.domain.strategy.model.entity.StrategyAwardEntity;
import com.hengyuss.domain.strategy.model.entity.StrategyEntity;
import com.hengyuss.domain.strategy.repository.IStrategyRepository;
import com.hengyuss.domain.strategy.service.armory.StrategyArmoryDispatch;
import java.math.BigDecimal;
import java.util.Collections;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

public class StrategyArmoryDispatchTest {

    @Test
    public void shouldInitializeRedisStockFromDatabaseSurplus() {
        IStrategyRepository repository = mock(IStrategyRepository.class);
        StrategyAwardEntity award = StrategyAwardEntity.builder()
                .strategyId(100006L)
                .awardId(102)
                .awardCount(100)
                .awardCountSurplus(7)
                .awardRate(BigDecimal.ONE)
                .sort(2)
                .build();

        when(repository.queryStrategyAwardListWithLatestStock(100006L))
                .thenReturn(Collections.singletonList(award));
        when(repository.queryStrategyEntityByStrategyId(100006L))
                .thenReturn(StrategyEntity.builder()
                        .strategyId(100006L)
                        .build());

        StrategyArmoryDispatch armory = new StrategyArmoryDispatch();
        ReflectionTestUtils.setField(armory, "repository", repository);

        armory.assembleLotteryStrategy(100006L);

        verify(repository).clearStrategyConfigCache();
        verify(repository).storeStrategyAwardSearchRateTables(
                anyString(), anyInt(), anyMap());
        verify(repository).cacheStrategyAwardCount(
                "big_market_strategy_award_count_key_100006_102", 7L);
        verify(repository, never()).cacheStrategyAwardCount(
                "big_market_strategy_award_count_key_100006_102", 100L);
        verify(repository, never()).queryStrategyAwardList(100006L);
    }
}
