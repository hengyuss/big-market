package com.hengyuss.domain.activity.service.armory;

import com.hengyuss.domain.activity.model.entity.RaffleActivitySkuEntity;
import com.hengyuss.domain.activity.repository.IRaffleActivityRepository;
import com.hengyuss.types.common.Constants;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.Date;
import java.util.List;

@Service
public class ActivityArmory implements IActivityArmory, IActivityDispatch{

    @Resource
    IRaffleActivityRepository repository;


    @Override
    public boolean assembleActivitySkuByActivityId(Long activityId) {
        List<RaffleActivitySkuEntity> skuEntityList = repository.queryActivitySkuListByActivityId(activityId);
        for (RaffleActivitySkuEntity activitySkuEntity : skuEntityList) {
            cachedActivitySkuCount(activitySkuEntity.getSku(), activitySkuEntity.getStockCount());
            repository.queryRaffleActivityCountByActivityCountId(activitySkuEntity.getActivityCountId());
        }
        repository.queryRaffleActivityByActivityId(activityId);
        return true;
    }

    @Override
    public boolean assembleActivityArmory(Long sku) {
        RaffleActivitySkuEntity activitySkuEntity = repository.queryActivitySku(sku);
        cachedActivitySkuCount(sku, activitySkuEntity.getStockCount());
        repository.queryRaffleActivityByActivityId(activitySkuEntity.getActivityId());
        repository.queryRaffleActivityCountByActivityCountId(activitySkuEntity.getActivityCountId());
        return true;
    }

    private void cachedActivitySkuCount(Long sku, Integer stockCount) {
        String cacheKey = Constants.RedisKey.ACTIVITY_SKU_STOCK_COUNT_KEY + sku;
        repository.cacheActivitySkuStockCount(cacheKey, stockCount);
    }

    @Override
    public boolean subtractionActivitySkuStock(Long sku, Date endDateTime) {
        String cacheKey = Constants.RedisKey.ACTIVITY_SKU_STOCK_COUNT_KEY + sku;
        return repository.subtractionActivitySkuStock(sku, cacheKey, endDateTime);
    }
}
