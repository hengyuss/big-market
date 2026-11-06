package com.hengyuss.domain.activity.service.armory;

import java.util.Date;

public interface IActivityDispatch {
    public boolean subtractionActivitySkuStock(Long activityId, Long sku, Date endDateTime);
}
