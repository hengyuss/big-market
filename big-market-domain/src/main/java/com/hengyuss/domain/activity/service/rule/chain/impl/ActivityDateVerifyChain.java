package com.hengyuss.domain.activity.service.rule.chain.impl;

import com.hengyuss.domain.activity.model.entity.RaffleActivityCountEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivityEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivitySkuEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Date;

@Component("raffle_activity_date_verify")
@Slf4j
public class ActivityDateVerifyChain extends AbstractRaffleActivityChain {

    @Override
    public void execute(RaffleActivitySkuEntity skuEntity, RaffleActivityEntity activityEntity, RaffleActivityCountEntity activityCountEntity) {
        Date beginDateTime = activityEntity.getBeginDateTime();
        Date endDateTime = activityEntity.getEndDateTime();
        Date now = new Date();
        if (now.before(beginDateTime) || now.after(endDateTime)) {
            log.warn("{} 在活动时间外进行抽奖 活动id{}, 开始时间{}, 结束时间{}", now, activityEntity.getActivityId(), beginDateTime, endDateTime);
            return;
        }
        next().execute(skuEntity, activityEntity, activityCountEntity);
    }
}
