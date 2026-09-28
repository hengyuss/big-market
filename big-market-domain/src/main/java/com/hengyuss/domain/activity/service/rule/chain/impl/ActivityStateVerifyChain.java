package com.hengyuss.domain.activity.service.rule.chain.impl;

import com.hengyuss.domain.activity.model.entity.RaffleActivityCountEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivityEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivitySkuEntity;
import com.hengyuss.domain.activity.model.valobj.ActivityStateVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component("raffle_activity_state_verify")
public class ActivityStateVerifyChain extends AbstractRaffleActivityChain {

    @Override
    public void execute(RaffleActivitySkuEntity skuEntity, RaffleActivityEntity activityEntity, RaffleActivityCountEntity activityCountEntity) {
        ActivityStateVO state = activityEntity.getState();
        if (!state.getCode().equals(ActivityStateVO.open.getCode())) {
            log.warn("{} 活动未开启", activityEntity.getActivityId());
            return;
        }
        next().execute(skuEntity, activityEntity, activityCountEntity);
    }
}
