package com.hengyuss.test.domain.activity;

import com.hengyuss.domain.activity.model.entity.RaffleActivityShopCartEntity;
import com.hengyuss.domain.activity.model.entity.UnpaidActivityOrderEntity;
import com.hengyuss.domain.activity.service.IRaffleActivityCountQuotaService;
import com.hengyuss.domain.activity.service.armory.IActivityArmory;
import lombok.extern.slf4j.Slf4j;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit4.SpringRunner;

import javax.annotation.Resource;

@Slf4j
@RunWith(SpringRunner.class)
@SpringBootTest
public class RaffleOrderTest {

    @Resource
    private IRaffleActivityCountQuotaService raffleOrder;
    @Resource
    private IActivityArmory activityArmory;

    @Before
    public void setUp() {
        log.info("装配活动：{}", activityArmory.assembleActivityArmory(9011L));
    }
    @Test
    public void test_createRaffleActivityOrder() {
        RaffleActivityShopCartEntity activityShopCartEntity = new RaffleActivityShopCartEntity();
        activityShopCartEntity.setUserId("demo0001");
        activityShopCartEntity.setSku(9011L);
        activityShopCartEntity.setOutBusinessNo("700091009111");
        UnpaidActivityOrderEntity order =
            raffleOrder.createRaffleActivityOrder(activityShopCartEntity);
        log.info("测试结果：{}", order);
    }

}
