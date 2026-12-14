package com.hengyuss.domain.activity.service.quota;

import com.hengyuss.domain.activity.model.aggregate.CreateQuotaOrderAggregate;
import com.hengyuss.domain.activity.model.entity.*;
import com.hengyuss.domain.activity.model.valobj.ActivitySkuStockTaskStatsVO;
import com.hengyuss.domain.activity.model.valobj.OrderStateVO;
import com.hengyuss.domain.activity.repository.IRaffleActivityRepository;
import com.hengyuss.domain.activity.service.IRaffleActivitySkuStock;
import com.hengyuss.domain.activity.service.quota.rule.chain.factory.RaffleActivityChainFactory;
import java.util.List;
import org.apache.commons.lang3.RandomStringUtils;
import org.springframework.stereotype.Service;

import java.util.Date;

@Service
public class RaffleActivityCountQuotaService extends AbstractRaffleActivityCountQuota implements IRaffleActivitySkuStock {




    public RaffleActivityCountQuotaService(IRaffleActivityRepository activityRepository, RaffleActivityChainFactory factory) {
        super(activityRepository, factory);
    }


    @Override
    protected CreateQuotaOrderAggregate buildOrderAggregate(RaffleActivityShopCartEntity activityShopCartEntity, RaffleActivitySkuEntity activitySkuEntity, RaffleActivityEntity activityEntity, RaffleActivityCountEntity activityCountEntity) {
        // 订单实体对象
        RaffleActivityOrderEntity activityOrderEntity = new RaffleActivityOrderEntity();
        activityOrderEntity.setUserId(activityShopCartEntity.getUserId());
        activityOrderEntity.setSku(activityShopCartEntity.getSku());
        activityOrderEntity.setActivityId(activityEntity.getActivityId());
        activityOrderEntity.setActivityName(activityEntity.getActivityName());
        activityOrderEntity.setStrategyId(activityEntity.getStrategyId());
        // 公司里一般会有专门的雪花算法UUID服务，我们这里直接生成个12位就可以了。
        activityOrderEntity.setOrderId(RandomStringUtils.randomNumeric(12));
        activityOrderEntity.setOrderTime(new Date());
        activityOrderEntity.setTotalCount(activityCountEntity.getTotalCount());
        activityOrderEntity.setDayCount(activityCountEntity.getDayCount());
        activityOrderEntity.setMonthCount(activityCountEntity.getMonthCount());
        activityOrderEntity.setPayAmount(activitySkuEntity.getProductAmount());
        activityOrderEntity.setState(OrderStateVO.completed);
        activityOrderEntity.setOutBusinessNo(activityShopCartEntity.getOutBusinessNo());

        // 构建聚合对象
        return CreateQuotaOrderAggregate.builder()
                .userId(activityShopCartEntity.getUserId())
                .activityId(activitySkuEntity.getActivityId())
                .totalCount(activityCountEntity.getTotalCount())
                .dayCount(activityCountEntity.getDayCount())
                .monthCount(activityCountEntity.getMonthCount())
                .activityOrderEntity(activityOrderEntity)
                .build();
    }

  @Override
  public List<String> claimDirtyKeys(int maxClaimCount, String token, long deadlineTimeMillis) {
    return activityRepository.claimActivitySkuStockDirtyKeys(maxClaimCount, token,
        deadlineTimeMillis);
  }

  @Override
  public ActivitySkuStockTaskStatsVO queryTaskStats() {
    return activityRepository.queryActivitySkuStockTaskStats();
  }

  @Override
  public void syncRedisSkuStock(List<String> dirtyKeys) {
    activityRepository.syncActivitySkuStock(dirtyKeys);
  }

  @Override
  public long ackDirtyKeys(String token, List<String> dirtyKeys) {
    return activityRepository.ackActivitySkuStockDirtyKeys(token, dirtyKeys);
  }

  @Override
  public long recoverExpiredDirtyKeys(long currentTimeMillis, int maxRecoverCount) {
    return activityRepository.recoverExpiredActivitySkuStockDirtyKeys(currentTimeMillis,
        maxRecoverCount);
  }

  @Override
  public long rescheduleDirtyKeys(String token, List<String> dirtyKeys, long retryTimeMillis) {
      return activityRepository.rescheduleActivitySkuStockDirtyKeys(token, dirtyKeys, retryTimeMillis);
  }

  @Override
  public List<String> renewDirtyKeyLeases(String token, List<String> dirtyKeys,
      long retryTimeMillis) {
      return activityRepository.renewDirtyKeyLeases(token, dirtyKeys, retryTimeMillis);
  }

  @Override
  public long incrementRetryCount(String token, String dirtyKey) {
    return activityRepository.incrementActivitySkuStockRetryCount(
        token,
        dirtyKey);
  }

  @Override
  public long deadLetterDirtyKey(
      String token,
      String dirtyKey,
      String reason,
      long deadTimeMillis) {

    return activityRepository.deadLetterActivitySkuStockDirtyKey(
        token,
        dirtyKey,
        reason,
        deadTimeMillis);
  }

  @Override
  public long replayDeadDirtyKey(String dirtyKey) {
    return activityRepository.replayDeadActivitySkuStockDirtyKey(dirtyKey);
  }

  @Override
  public RaffleActivityAccountEntity queryActivityAccountEntity(Long activityId, String userId) {

      return activityRepository.queryActivityAccountEntity(activityId, userId);
  }

  @Override
  public Integer queryRaffleActivityAccountPartakeCount(Long activityId, String userId) {
      return activityRepository.queryRaffleActivityAccountPartakeCount(activityId, userId);
  }

  @Override
  public void updateOrder(DeliveryOrderEntity deliveryOrderEntity) {
    activityRepository.updateOrder(deliveryOrderEntity);
  }

  @Override
  public Integer queryRaffleActivityAccountDayPartakeCount(Long activityId, String userId) {
    return activityRepository.queryRaffleActivityAccountDayPartakeCount(activityId, userId);
  }
}
