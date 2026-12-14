package com.hengyuss.test.infrastructure;

import com.hengyuss.infrastructure.dao.IRaffleActivityOrderDao;
import com.hengyuss.infrastructure.dao.po.RaffleActivityOrderPO;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang.RandomStringUtils;
import org.jeasy.random.EasyRandom;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit4.SpringRunner;

import javax.annotation.Resource;
import java.util.Date;

@Slf4j
@RunWith(SpringRunner.class)
@SpringBootTest
public class RaffleActivityDaoTest {
    @Resource
    private IRaffleActivityOrderDao raffleActivityOrderDao;

    private final EasyRandom easyRandom = new EasyRandom();

    @Test
    public void test() {
        RaffleActivityOrderPO raffleActivityOrderPO = new RaffleActivityOrderPO();
        raffleActivityOrderPO.setSku(9011L);
        raffleActivityOrderPO.setTotalCount(1);
        raffleActivityOrderPO.setDayCount(1);
        raffleActivityOrderPO.setMonthCount(1);
        raffleActivityOrderPO.setActivityId(100301L);
        raffleActivityOrderPO.setUserId("hengyuss");
        raffleActivityOrderPO.setActivityName("test_campaign");
        raffleActivityOrderPO.setStrategyId(100006L);
        raffleActivityOrderPO.setOrderId(RandomStringUtils.randomNumeric(12));
        raffleActivityOrderPO.setOrderTime(new Date());
        raffleActivityOrderPO.setState("completed");
        raffleActivityOrderPO.setOutBusinessNo(RandomStringUtils.randomNumeric(12));
        raffleActivityOrderDao.insert(raffleActivityOrderPO);
    }

    @Test
    public void test_random_insert() {
        for (int i = 0; i < 50; i++) {
            RaffleActivityOrderPO raffleActivityOrderPO = new RaffleActivityOrderPO();
            raffleActivityOrderPO.setSku(9011L);
            raffleActivityOrderPO.setTotalCount(1);
            raffleActivityOrderPO.setDayCount(1);
            raffleActivityOrderPO.setMonthCount(1);
            raffleActivityOrderPO.setActivityId(100301L);
            raffleActivityOrderPO.setUserId(easyRandom.nextObject(String.class));
            raffleActivityOrderPO.setActivityName("test_campaign");
            raffleActivityOrderPO.setStrategyId(100006L);
            raffleActivityOrderPO.setOrderId(RandomStringUtils.randomNumeric(12));
            raffleActivityOrderPO.setOrderTime(new Date());
            raffleActivityOrderPO.setState("completed");
            raffleActivityOrderPO.setOutBusinessNo(RandomStringUtils.randomNumeric(12));
            raffleActivityOrderDao.insert(raffleActivityOrderPO);
        }
    }
}
