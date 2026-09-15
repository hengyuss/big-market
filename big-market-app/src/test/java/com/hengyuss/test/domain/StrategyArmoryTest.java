package com.hengyuss.test.domain;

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

}
