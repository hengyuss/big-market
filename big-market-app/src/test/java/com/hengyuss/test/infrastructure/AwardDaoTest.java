package com.hengyuss.test.infrastructure;

import com.alibaba.fastjson.JSON;
import com.hengyuss.infrastructure.dao.IAwardDao;
import com.hengyuss.infrastructure.dao.po.AwardPO;
import lombok.extern.slf4j.Slf4j;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit4.SpringRunner;

import javax.annotation.Resource;

@Slf4j
@RunWith(SpringRunner.class)
@SpringBootTest
public class AwardDaoTest {

    @Resource
    private IAwardDao awardDao;

    @Test
    public void test_query(){
        AwardPO awardPO = awardDao.queryByPrimaryId(1L);
        log.info("awardpo is {}", JSON.toJSONString(awardPO));
    }
}
