package com.hengyuss.domain.activity.service.quota.rule.chain.impl;

import com.hengyuss.domain.activity.model.entity.RaffleActivityCountEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivityEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivitySkuEntity;
import com.hengyuss.domain.activity.model.valobj.ActivityStateVO;
import com.hengyuss.types.enums.ResponseCode;
import com.hengyuss.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component("raffle_activity_state_verify")
public class ActivityStateVerifyChain extends AbstractRaffleActivityChain {

    @Override
    public boolean execute(RaffleActivitySkuEntity skuEntity, RaffleActivityEntity activityEntity, RaffleActivityCountEntity activityCountEntity) {
        ActivityStateVO state = activityEntity.getState();
        if (!state.getCode().equals(ActivityStateVO.open.getCode())) {
            log.warn("{} 活动未开启", activityEntity.getActivityId());
            throw new AppException(ResponseCode.ACTIVITY_STATE_ERROR.getCode(), ResponseCode.ACTIVITY_STATE_ERROR.getInfo());
        }
        return next().execute(skuEntity, activityEntity, activityCountEntity);
    }
}
