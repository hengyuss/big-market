package com.hengyuss.domain.activity.service.product;

import com.hengyuss.domain.activity.model.entity.SkuProductEntity;
import com.hengyuss.domain.activity.repository.IRaffleActivityRepository;
import com.hengyuss.domain.activity.service.IRaffleActivitySkuProductService;
import java.util.List;
import javax.annotation.Resource;
import org.springframework.stereotype.Service;

/**
 * @author Fuzhengwei bugstack.cn @小傅哥
 * @description sku商品服务
 * @create 2024-06-15 09:30
 */
@Service
public class RaffleActivitySkuProductService implements IRaffleActivitySkuProductService {

    @Resource
    private IRaffleActivityRepository repository;

    @Override
    public List<SkuProductEntity> querySkuProductEntityListByActivityId(Long activityId) {
        return repository.querySkuProductEntityListByActivityId(activityId);
    }

}
