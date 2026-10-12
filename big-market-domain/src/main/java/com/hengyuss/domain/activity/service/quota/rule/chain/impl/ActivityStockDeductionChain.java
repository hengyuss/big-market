package com.hengyuss.domain.activity.service.quota.rule.chain.impl;

import com.hengyuss.domain.activity.model.entity.RaffleActivityCountEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivityEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivitySkuEntity;
import com.hengyuss.domain.activity.model.valobj.ActivitySkuStockKeyVO;
import com.hengyuss.domain.activity.repository.IRaffleActivityRepository;
import com.hengyuss.domain.activity.service.armory.IActivityDispatch;
import com.hengyuss.types.enums.ResponseCode;
import com.hengyuss.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

@Component("raffle_activity_stock_deduction")
@Slf4j
public class ActivityStockDeductionChain extends AbstractRaffleActivityChain{

    @Resource
    IRaffleActivityRepository activityRepository;

    @Resource
    IActivityDispatch activityDispatch;

    @Override
    public boolean execute(RaffleActivitySkuEntity skuEntity, RaffleActivityEntity activityEntity, RaffleActivityCountEntity activityCountEntity) {
        log.info("活动责任链-商品库存处理【有效期、状态、库存(sku)】开始。sku:{} activityId:{}", skuEntity.getSku(), activityEntity.getActivityId());
        boolean status = activityDispatch.subtractionActivitySkuStock(skuEntity.getSku(), activityEntity.getEndDateTime());
        if (status) {
            log.info("活动责任链-商品库存处理【有效期、状态、库存(sku)】成功。sku:{} activityId:{}", skuEntity.getSku(), activityEntity.getActivityId());
            activityRepository.activitySkuStockConsumeSendQueue(ActivitySkuStockKeyVO.builder()
                    .sku(skuEntity.getSku())
                    .activityId(activityEntity.getActivityId())
                    .build());
            return true;
        }
        throw new AppException(ResponseCode.ACTIVITY_SKU_STOCK_ERROR.getCode(), ResponseCode.ACTIVITY_SKU_STOCK_ERROR.getInfo());
    }

}
