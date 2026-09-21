package com.hengyuss.test.domain;

import com.hengyuss.domain.strategy.model.entity.RaffleAwardEntity;
import com.hengyuss.domain.strategy.model.entity.RaffleFactorEntity;
import com.hengyuss.domain.strategy.service.IRaffleStrategy;
import com.hengyuss.domain.strategy.service.armory.IStrategyArmory;
import com.hengyuss.domain.strategy.service.armory.IStrategyDispatch;
import lombok.extern.slf4j.Slf4j;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit4.SpringRunner;

import javax.annotation.Resource;

@Slf4j
@SpringBootTest
@RunWith(SpringRunner.class)
public class StrategyArmoryTest {

    @Resource
    private IStrategyArmory strategyArmory;
    @Resource
    private IStrategyDispatch strategyDispatch;
    @Resource
    private IRaffleStrategy raffleStrategy;

    @Before
    public void test() {
        strategyArmory.assembleLotteryStrategy(100001L);
    }

    @Test
    public void test_getAwardId() {
        log.info("测试 抽奖 {}", strategyDispatch.getRandomAwardId(100001L));
        log.info("测试 抽奖 {}", strategyDispatch.getRandomAwardId(100001L));
        log.info("测试 抽奖 {}", strategyDispatch.getRandomAwardId(100001L));
        log.info("测试 抽奖 {}", strategyDispatch.getRandomAwardId(100001L));
        log.info("测试 抽奖 {}", strategyDispatch.getRandomAwardId(100001L));
    }

    @Test
    public void test_rule_getAwardId(){
        log.info("测试 抽取含有规则策略的奖品, {}", strategyDispatch.getRandomAwardId(100001L, "6000"));
    }

    @Test
    public void test_default_raffle_strategy(){
        RaffleFactorEntity raffleFactorEntity = new RaffleFactorEntity();
        raffleFactorEntity.setUserId("user005");
        raffleFactorEntity.setStrategyId(100001L);
        RaffleAwardEntity raffleAwardEntity = raffleStrategy.performRaffle(raffleFactorEntity);
        log.info("权重抽奖测试 {}", raffleAwardEntity.getAwardId());
    }

    @Test
    public void test_raffle_strategy(){
        RaffleFactorEntity factorEntity = RaffleFactorEntity
                .builder()
                .userId("user")
                .strategyId(100001L)
                .awardId(101)
                .build();
        raffleStrategy.performRaffle(factorEntity);
    }

}
