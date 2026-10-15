package com.hengyuss.infrastructure.dao;

import com.hengyuss.domain.activity.model.entity.RaffleActivitySkuEntity;
import com.hengyuss.infrastructure.dao.po.RaffleActivitySkuPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 抽奖活动商品表数据访问接口。
 */
@Mapper
public interface IRaffleActivitySkuDao {

    RaffleActivitySkuPO queryByPrimaryId(@Param("id") Long id);

    RaffleActivitySkuPO queryBySku(@Param("sku") Long sku);

    /** 新增记录，返回影响行数并回填自增ID。 */
    int insert(RaffleActivitySkuPO po);

    void updateActivitySkuStock(Long sku);

    void clearActivitySkuStock(Long sku);

    List<RaffleActivitySkuPO> queryActivitySkuListByActivityId(Long activityId);
}
