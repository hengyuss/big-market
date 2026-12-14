package com.hengyuss.infrastructure.repository;

import cn.bugstack.middleware.db.router.strategy.IDBRouterStrategy;
import com.hengyuss.domain.activity.event.ActivitySkuStockZeroMessageEvent;
import com.hengyuss.domain.activity.model.aggregate.CreatePartakeOrderAggregate;
import com.hengyuss.domain.activity.model.aggregate.CreateQuotaOrderAggregate;
import com.hengyuss.domain.activity.model.entity.*;
import com.hengyuss.domain.activity.model.valobj.ActivitySkuStockTaskStatsVO;
import com.hengyuss.domain.activity.model.valobj.ActivityStateVO;
import com.hengyuss.domain.activity.model.valobj.UserRaffleOrderStateVO;
import com.hengyuss.domain.activity.repository.IRaffleActivityRepository;
import com.hengyuss.infrastructure.dao.*;
import com.hengyuss.infrastructure.dao.po.*;
import com.hengyuss.infrastructure.event.EventPublisher;
import com.hengyuss.infrastructure.redis.IRedisService;
import com.hengyuss.types.common.Constants;
import com.hengyuss.types.enums.ResponseCode;
import com.hengyuss.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Slf4j
@Repository
public class ActivityRepository implements IRaffleActivityRepository {

  @Resource
  private IRedisService redisService;
  @Resource
  private IRaffleActivityDao raffleActivityDao;
  @Resource
  private IRaffleActivitySkuDao raffleActivitySkuDao;
  @Resource
  private IRaffleActivityCountDao raffleActivityCountDao;
  @Resource
  private IRaffleActivityOrderDao raffleActivityOrderDao;
  @Resource
  private IRaffleActivityAccountDao raffleActivityAccountDao;
  @Resource
  private TransactionTemplate transactionTemplate;
  @Resource
  private IDBRouterStrategy dbRouter;
  @Resource
  private EventPublisher eventPublisher;
  @Resource
  private ActivitySkuStockZeroMessageEvent activitySkuStockZeroMessageEvent;
  @Resource
  private IUserRaffleOrderDao userRaffleOrderDao;
  @Resource
  private IRaffleActivityAccountMonthDao raffleActivityAccountMonthDao;
  @Resource
  private IRaffleActivityAccountDayDao raffleActivityAccountDayDao;


  @Override
  public RaffleActivitySkuEntity queryActivitySku(Long sku) {
    RaffleActivitySkuPO raffleActivitySku = raffleActivitySkuDao.queryBySku(sku);
    return RaffleActivitySkuEntity.builder()
        .sku(raffleActivitySku.getSku())
        .activityId(raffleActivitySku.getActivityId())
        .activityCountId(raffleActivitySku.getActivityCountId())
        .stockCount(raffleActivitySku.getStockCount())
        .stockCountSurplus(raffleActivitySku.getStockCountSurplus())
        .productAmount(raffleActivitySku.getProductAmount())
        .build();
  }

  @Override
  public RaffleActivityEntity queryRaffleActivityByActivityId(Long activityId) {
    // 优先从缓存获取
    String cacheKey = Constants.RedisKey.ACTIVITY_KEY + activityId;
    RaffleActivityEntity activityEntity = redisService.getValue(cacheKey);
    if (null != activityEntity) {
      return activityEntity;
    }
    // 从库中获取数据
    RaffleActivityPO raffleActivity = raffleActivityDao.queryByActivityId(activityId);
    activityEntity = RaffleActivityEntity.builder()
        .activityId(raffleActivity.getActivityId())
        .activityName(raffleActivity.getActivityName())
        .activityDesc(raffleActivity.getActivityDesc())
        .beginDateTime(raffleActivity.getBeginDateTime())
        .endDateTime(raffleActivity.getEndDateTime())
        .strategyId(raffleActivity.getStrategyId())
        .state(ActivityStateVO.valueOf(raffleActivity.getState()))
        .build();
    redisService.setValue(cacheKey, activityEntity);
    return activityEntity;
  }

  @Override
  public RaffleActivityCountEntity queryRaffleActivityCountByActivityCountId(Long activityCountId) {
    // 优先从缓存获取
    String cacheKey = Constants.RedisKey.ACTIVITY_COUNT_KEY + activityCountId;
    RaffleActivityCountEntity activityCountEntity = redisService.getValue(cacheKey);
    if (null != activityCountEntity) {
      return activityCountEntity;
    }
    // 从库中获取数据
    RaffleActivityCountPO raffleActivityCount = raffleActivityCountDao.queryByActivityCountId(
        activityCountId);
    activityCountEntity = RaffleActivityCountEntity.builder()
        .activityCountId(raffleActivityCount.getActivityCountId())
        .totalCount(raffleActivityCount.getTotalCount())
        .dayCount(raffleActivityCount.getDayCount())
        .monthCount(raffleActivityCount.getMonthCount())
        .build();
    redisService.setValue(cacheKey, activityCountEntity);
    return activityCountEntity;
  }

  @Override
  public void doSaveNoPayOrder(CreateQuotaOrderAggregate createQuotaOrderAggregate) {
    // 订单对象
    RaffleActivityOrderEntity activityOrderEntity = createQuotaOrderAggregate.getActivityOrderEntity();
    RaffleActivityOrderPO raffleActivityOrder = new RaffleActivityOrderPO();
    raffleActivityOrder.setUserId(activityOrderEntity.getUserId());
    raffleActivityOrder.setSku(activityOrderEntity.getSku());
    raffleActivityOrder.setActivityId(activityOrderEntity.getActivityId());
    raffleActivityOrder.setActivityName(activityOrderEntity.getActivityName());
    raffleActivityOrder.setStrategyId(activityOrderEntity.getStrategyId());
    raffleActivityOrder.setOrderId(activityOrderEntity.getOrderId());
    raffleActivityOrder.setOrderTime(activityOrderEntity.getOrderTime());
    raffleActivityOrder.setTotalCount(activityOrderEntity.getTotalCount());
    raffleActivityOrder.setDayCount(activityOrderEntity.getDayCount());
    raffleActivityOrder.setMonthCount(activityOrderEntity.getMonthCount());
    raffleActivityOrder.setTotalCount(createQuotaOrderAggregate.getTotalCount());
    raffleActivityOrder.setDayCount(createQuotaOrderAggregate.getDayCount());
    raffleActivityOrder.setMonthCount(createQuotaOrderAggregate.getMonthCount());
    raffleActivityOrder.setState(activityOrderEntity.getState().getCode());
    raffleActivityOrder.setOutBusinessNo(activityOrderEntity.getOutBusinessNo());

    // 账户对象
    RaffleActivityAccountPO raffleActivityAccount = new RaffleActivityAccountPO();
    raffleActivityAccount.setUserId(createQuotaOrderAggregate.getUserId());
    raffleActivityAccount.setActivityId(createQuotaOrderAggregate.getActivityId());
    raffleActivityAccount.setTotalCount(createQuotaOrderAggregate.getTotalCount());
    raffleActivityAccount.setTotalCountSurplus(createQuotaOrderAggregate.getTotalCount());
    raffleActivityAccount.setDayCount(createQuotaOrderAggregate.getDayCount());
    raffleActivityAccount.setDayCountSurplus(createQuotaOrderAggregate.getDayCount());
    raffleActivityAccount.setMonthCount(createQuotaOrderAggregate.getMonthCount());
    raffleActivityAccount.setMonthCountSurplus(createQuotaOrderAggregate.getMonthCount());

    // 账户对象 - 月
    RaffleActivityAccountMonthPO raffleActivityAccountMonth = new RaffleActivityAccountMonthPO();
    raffleActivityAccountMonth.setUserId(createQuotaOrderAggregate.getUserId());
    raffleActivityAccountMonth.setActivityId(createQuotaOrderAggregate.getActivityId());
    raffleActivityAccountMonth.setMonth(raffleActivityAccountMonth.currentMonth());
    raffleActivityAccountMonth.setMonthCount(createQuotaOrderAggregate.getMonthCount());
    raffleActivityAccountMonth.setMonthCountSurplus(createQuotaOrderAggregate.getMonthCount());

    // 账户对象 - 日
    RaffleActivityAccountDayPO raffleActivityAccountDay = new RaffleActivityAccountDayPO();
    raffleActivityAccountDay.setUserId(createQuotaOrderAggregate.getUserId());
    raffleActivityAccountDay.setActivityId(createQuotaOrderAggregate.getActivityId());
    raffleActivityAccountDay.setDay(raffleActivityAccountDay.currentDay());
    raffleActivityAccountDay.setDayCount(createQuotaOrderAggregate.getDayCount());
    raffleActivityAccountDay.setDayCountSurplus(createQuotaOrderAggregate.getDayCount());

    String userId = createQuotaOrderAggregate.getUserId();
    dbRouter.doRouter(userId);
    transactionTemplate.execute(status -> {
      try {
        raffleActivityOrderDao.insert(raffleActivityOrder);
        int updated = raffleActivityAccountDao.updateAccountQuota(raffleActivityAccount);
        if (updated == 0) {
          raffleActivityAccountDao.insert(raffleActivityAccount);
        }
        raffleActivityAccountMonthDao.addAccountQuota(raffleActivityAccountMonth);
        raffleActivityAccountDayDao.addAccountQuota(raffleActivityAccountDay);
        return 1;
      } catch (DuplicateKeyException e) {
        status.setRollbackOnly();
        log.error("写入订单记录，唯一索引冲突 userId: {} activityId: {} sku: {}",
            activityOrderEntity.getUserId(), activityOrderEntity.getActivityId(),
            activityOrderEntity.getSku(), e);
        throw new AppException(ResponseCode.INDEX_DUP.getCode());

      } finally {
        dbRouter.clear();
      }
    });
  }

  @Override
  public void cacheActivitySkuStockCount(String cacheKey, Integer stockCount) {
    if (redisService.isExists(cacheKey)) {
      return;
    }
    redisService.setAtomicLong(cacheKey, stockCount);
  }

  @Override
  public boolean subtractionActivitySkuStock(Long activityId, Long sku, String cacheKey) {
    String dirtyMember = activityId + Constants.UNDERLINE + sku;
    long surplus = redisService.decrementAndMarkDirty(cacheKey,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_DIRTY_KEY, dirtyMember);
    if (surplus == 0) {
      try {
        eventPublisher.publish(activitySkuStockZeroMessageEvent.topic(),
            activitySkuStockZeroMessageEvent.buildEventMessage(sku));
      } catch (Exception e) {
        log.error("活动 SKU 库存归零通知发送失败，不影响库存脏状态同步 sku:{}", sku, e);
      }
      return true;
    } else if (surplus < 0) {
      return false;
    }
    return true;
  }

  @Override
  public void saveCreatePartakeOrderAggregate(
      CreatePartakeOrderAggregate createPartakeOrderAggregate) {
    try {
      String userId = createPartakeOrderAggregate.getUserId();
      Long activityId = createPartakeOrderAggregate.getActivityId();
      RaffleActivityAccountEntity activityAccountEntity = createPartakeOrderAggregate.getActivityAccountEntity();
      RaffleActivityAccountMonthEntity activityAccountMonthEntity = createPartakeOrderAggregate.getActivityAccountMonthEntity();
      RaffleActivityAccountDayEntity activityAccountDayEntity = createPartakeOrderAggregate.getActivityAccountDayEntity();
      UserRaffleOrderEntity userRaffleOrderEntity = createPartakeOrderAggregate.getUserRaffleOrderEntity();

      // 统一切换路由，以下事务内的所有操作，都走一个路由
      dbRouter.doRouter(userId);
      transactionTemplate.execute(status -> {
        try {
          // 1. 更新总账户
          int totalCount = raffleActivityAccountDao.updateActivityAccountSubtractionQuota(
              RaffleActivityAccountEntity.builder()
                  .userId(userId)
                  .activityId(activityId)
                  .build());
          if (1 != totalCount) {
            status.setRollbackOnly();
            log.warn("写入创建参与活动记录，更新总账户额度不足，异常 userId: {} activityId: {}",
                userId, activityId);
            throw new AppException(ResponseCode.ACCOUNT_QUOTA_ERROR.getCode(),
                ResponseCode.ACCOUNT_QUOTA_ERROR.getInfo());
          }

          // 2. 创建或更新月账户，true - 存在则更新，false - 不存在则插入
          if (createPartakeOrderAggregate.isExistAccountMonth()) {
            int updateMonthCount = raffleActivityAccountMonthDao.updateActivityAccountMonthSubtractionQuota(
                RaffleActivityAccountMonthPO.builder()
                    .userId(userId)
                    .activityId(activityId)
                    .month(activityAccountMonthEntity.getMonth())
                    .build());
            if (1 != updateMonthCount) {
              // 未更新成功则回滚
              status.setRollbackOnly();
              log.warn(
                  "写入创建参与活动记录，更新月账户额度不足，异常 userId: {} activityId: {} month: {}",
                  userId, activityId, activityAccountMonthEntity.getMonth());
              throw new AppException(ResponseCode.ACCOUNT_MONTH_QUOTA_ERROR.getCode(),
                  ResponseCode.ACCOUNT_MONTH_QUOTA_ERROR.getInfo());
            }
          } else {
            raffleActivityAccountMonthDao.insertActivityAccountMonth(
                RaffleActivityAccountMonthPO.builder()
                    .userId(activityAccountMonthEntity.getUserId())
                    .activityId(activityAccountMonthEntity.getActivityId())
                    .month(activityAccountMonthEntity.getMonth())
                    .monthCount(activityAccountMonthEntity.getMonthCount())
                    .monthCountSurplus(activityAccountMonthEntity.getMonthCountSurplus() - 1)
                    .build());
            // 新创建月账户，则更新总账表中月镜像额度
            raffleActivityAccountDao.updateActivityAccountMonthSurplusImageQuota(
                RaffleActivityAccountPO.builder()
                    .userId(userId)
                    .activityId(activityId)
                    .monthCountSurplus(activityAccountEntity.getMonthCountSurplus())
                    .build());
          }

          // 3. 创建或更新日账户，true - 存在则更新，false - 不存在则插入
          if (createPartakeOrderAggregate.isExistAccountDay()) {
            int updateDayCount = raffleActivityAccountDayDao.updateActivityAccountDaySubtractionQuota(
                RaffleActivityAccountDayPO.builder()
                    .userId(userId)
                    .activityId(activityId)
                    .day(activityAccountDayEntity.getDay())
                    .build());
            if (1 != updateDayCount) {
              // 未更新成功则回滚
              status.setRollbackOnly();
              log.warn(
                  "写入创建参与活动记录，更新日账户额度不足，异常 userId: {} activityId: {} day: {}",
                  userId, activityId, activityAccountDayEntity.getDay());
              throw new AppException(ResponseCode.ACCOUNT_DAY_QUOTA_ERROR.getCode(),
                  ResponseCode.ACCOUNT_DAY_QUOTA_ERROR.getInfo());
            }
          } else {
            raffleActivityAccountDayDao.insertActivityAccountDay(
                RaffleActivityAccountDayPO.builder()
                    .userId(activityAccountDayEntity.getUserId())
                    .activityId(activityAccountDayEntity.getActivityId())
                    .day(activityAccountDayEntity.getDay())
                    .dayCount(activityAccountDayEntity.getDayCount())
                    .dayCountSurplus(activityAccountDayEntity.getDayCountSurplus() - 1)
                    .build());
            // 新创建日账户，则更新总账表中日镜像额度
            raffleActivityAccountDao.updateActivityAccountDaySurplusImageQuota(
                RaffleActivityAccountPO.builder()
                    .userId(userId)
                    .activityId(activityId)
                    .dayCountSurplus(activityAccountEntity.getDayCountSurplus())
                    .build());
          }

          // 4. 写入参与活动订单
          userRaffleOrderDao.insert(UserRaffleOrderPO.builder()
              .userId(userRaffleOrderEntity.getUserId())
              .activityId(userRaffleOrderEntity.getActivityId())
              .activityName(userRaffleOrderEntity.getActivityName())
              .strategyId(userRaffleOrderEntity.getStrategyId())
              .orderId(userRaffleOrderEntity.getOrderId())
              .orderTime(userRaffleOrderEntity.getOrderTime())
              .orderState(userRaffleOrderEntity.getOrderState().getCode())
              .build());

          return 1;
        } catch (DuplicateKeyException e) {
          status.setRollbackOnly();
          log.error("写入创建参与活动记录，唯一索引冲突 userId: {} activityId: {}", userId,
              activityId, e);
          throw new AppException(ResponseCode.INDEX_DUP.getCode(), e);
        }
      });
    } finally {
      dbRouter.clear();
    }

  }

  @Override
  public UserRaffleOrderEntity queryNoUsedRaffleOrder(
      PartakeRaffleActivityEntity partakeRaffleActivityEntity) {
    // 查询数据
    UserRaffleOrderPO userRaffleOrderReq = new UserRaffleOrderPO();
    userRaffleOrderReq.setUserId(partakeRaffleActivityEntity.getUserId());
    userRaffleOrderReq.setActivityId(partakeRaffleActivityEntity.getActivityId());
    UserRaffleOrderPO userRaffleOrderRes = userRaffleOrderDao.queryNoUsedRaffleOrder(
        userRaffleOrderReq);
    if (null == userRaffleOrderRes) {
      return null;
    }
    // 封装结果
    UserRaffleOrderEntity userRaffleOrderEntity = new UserRaffleOrderEntity();
    userRaffleOrderEntity.setUserId(userRaffleOrderRes.getUserId());
    userRaffleOrderEntity.setActivityId(userRaffleOrderRes.getActivityId());
    userRaffleOrderEntity.setActivityName(userRaffleOrderRes.getActivityName());
    userRaffleOrderEntity.setStrategyId(userRaffleOrderRes.getStrategyId());
    userRaffleOrderEntity.setOrderId(userRaffleOrderRes.getOrderId());
    userRaffleOrderEntity.setOrderTime(userRaffleOrderRes.getOrderTime());
    userRaffleOrderEntity.setOrderState(
        UserRaffleOrderStateVO.valueOf(userRaffleOrderRes.getOrderState()));
    return userRaffleOrderEntity;
  }

  @Override
  public RaffleActivityAccountEntity queryRaffleActivityAccountByUserId(String userId,
      Long activityId) {
    // 1. 查询账户
    RaffleActivityAccountPO raffleActivityAccountReq = new RaffleActivityAccountPO();
    raffleActivityAccountReq.setUserId(userId);
    raffleActivityAccountReq.setActivityId(activityId);
    RaffleActivityAccountPO raffleActivityAccountRes = raffleActivityAccountDao.queryActivityAccountByUserId(
        raffleActivityAccountReq);
    if (null == raffleActivityAccountRes) {
      return null;
    }
    // 2. 转换对象
    return RaffleActivityAccountEntity.builder()
        .userId(raffleActivityAccountRes.getUserId())
        .activityId(raffleActivityAccountRes.getActivityId())
        .totalCount(raffleActivityAccountRes.getTotalCount())
        .totalCountSurplus(raffleActivityAccountRes.getTotalCountSurplus())
        .dayCount(raffleActivityAccountRes.getDayCount())
        .dayCountSurplus(raffleActivityAccountRes.getDayCountSurplus())
        .monthCount(raffleActivityAccountRes.getMonthCount())
        .monthCountSurplus(raffleActivityAccountRes.getMonthCountSurplus())
        .build();
  }

  @Override
  public RaffleActivityAccountMonthEntity queryActivityAccountMonthByUserId(String userId,
      Long activityId, String month) {
    // 1. 查询账户
    RaffleActivityAccountMonthPO raffleActivityAccountMonthReq = new RaffleActivityAccountMonthPO();
    raffleActivityAccountMonthReq.setUserId(userId);
    raffleActivityAccountMonthReq.setActivityId(activityId);
    raffleActivityAccountMonthReq.setMonth(month);
    RaffleActivityAccountMonthPO raffleActivityAccountMonthRes = raffleActivityAccountMonthDao.queryActivityAccountMonthByUserId(
        raffleActivityAccountMonthReq);
    if (null == raffleActivityAccountMonthRes) {
      return null;
    }
    // 2. 转换对象
    return RaffleActivityAccountMonthEntity.builder()
        .userId(raffleActivityAccountMonthRes.getUserId())
        .activityId(raffleActivityAccountMonthRes.getActivityId())
        .month(raffleActivityAccountMonthRes.getMonth())
        .monthCount(raffleActivityAccountMonthRes.getMonthCount())
        .monthCountSurplus(raffleActivityAccountMonthRes.getMonthCountSurplus())
        .build();
  }

  @Override
  public RaffleActivityAccountDayEntity queryActivityAccountDayByUserId(String userId,
      Long activityId, String day) {
    // 1. 查询账户
    RaffleActivityAccountDayPO raffleActivityAccountDayReq = new RaffleActivityAccountDayPO();
    raffleActivityAccountDayReq.setUserId(userId);
    raffleActivityAccountDayReq.setActivityId(activityId);
    raffleActivityAccountDayReq.setDay(day);
    RaffleActivityAccountDayPO raffleActivityAccountDayRes = raffleActivityAccountDayDao.queryActivityAccountDayByUserId(
        raffleActivityAccountDayReq);
    if (null == raffleActivityAccountDayRes) {
      return null;
    }
    // 2. 转换对象
    return RaffleActivityAccountDayEntity.builder()
        .userId(raffleActivityAccountDayRes.getUserId())
        .activityId(raffleActivityAccountDayRes.getActivityId())
        .day(raffleActivityAccountDayRes.getDay())
        .dayCount(raffleActivityAccountDayRes.getDayCount())
        .dayCountSurplus(raffleActivityAccountDayRes.getDayCountSurplus())
        .build();
  }

  @Override
  public List<RaffleActivitySkuEntity> queryActivitySkuListByActivityId(Long activityId) {
    List<RaffleActivitySkuPO> raffleActivitySkus = raffleActivitySkuDao.queryActivitySkuListByActivityId(
        activityId);
    List<RaffleActivitySkuEntity> activitySkuEntities = new ArrayList<>(raffleActivitySkus.size());
    for (RaffleActivitySkuPO raffleActivitySku : raffleActivitySkus) {
      RaffleActivitySkuEntity activitySkuEntity = new RaffleActivitySkuEntity();
      activitySkuEntity.setSku(raffleActivitySku.getSku());
      activitySkuEntity.setActivityCountId(raffleActivitySku.getActivityCountId());
      activitySkuEntity.setStockCount(raffleActivitySku.getStockCount());
      activitySkuEntity.setStockCountSurplus(raffleActivitySku.getStockCountSurplus());
      activitySkuEntities.add(activitySkuEntity);
    }
    return activitySkuEntities;
  }

  @Override
  public RaffleActivityAccountEntity queryActivityAccountEntity(Long activityId, String userId) {
    // 1. 查询总账户额度
    RaffleActivityAccountPO raffleActivityAccount = raffleActivityAccountDao.queryActivityAccountByUserId(RaffleActivityAccountPO.builder()
        .activityId(activityId)
        .userId(userId)
        .build());

    if (null == raffleActivityAccount) {
      return RaffleActivityAccountEntity.builder()
          .activityId(activityId)
          .userId(userId)
          .totalCount(0)
          .totalCountSurplus(0)
          .monthCount(0)
          .monthCountSurplus(0)
          .dayCount(0)
          .dayCountSurplus(0)
          .build();
    }

    // 2. 查询月账户额度
    RaffleActivityAccountMonthPO raffleActivityAccountMonth = raffleActivityAccountMonthDao.queryActivityAccountMonthByUserId(RaffleActivityAccountMonthPO.builder()
        .activityId(activityId)
        .userId(userId)
        .build());

    // 3. 查询日账户额度
    RaffleActivityAccountDayPO raffleActivityAccountDay = raffleActivityAccountDayDao.queryActivityAccountDayByUserId(RaffleActivityAccountDayPO.builder()
        .activityId(activityId)
        .userId(userId)
        .build());

    // 组装对象
    RaffleActivityAccountEntity activityAccountEntity = new RaffleActivityAccountEntity();
    activityAccountEntity.setUserId(userId);
    activityAccountEntity.setActivityId(activityId);
    activityAccountEntity.setTotalCount(raffleActivityAccount.getTotalCount());
    activityAccountEntity.setTotalCountSurplus(raffleActivityAccount.getTotalCountSurplus());

    // 如果没有创建日账户，则从总账户中获取日总额度填充。「当新创建日账户时，会获得总账户额度」
    if (null == raffleActivityAccountDay) {
      activityAccountEntity.setDayCount(raffleActivityAccount.getDayCount());
      activityAccountEntity.setDayCountSurplus(raffleActivityAccount.getDayCount());
    } else {
      activityAccountEntity.setDayCount(raffleActivityAccountDay.getDayCount());
      activityAccountEntity.setDayCountSurplus(raffleActivityAccountDay.getDayCountSurplus());
    }

    // 如果没有创建月账户，则从总账户中获取月总额度填充。「当新创建日账户时，会获得总账户额度」
    if (null == raffleActivityAccountMonth) {
      activityAccountEntity.setMonthCount(raffleActivityAccount.getMonthCount());
      activityAccountEntity.setMonthCountSurplus(raffleActivityAccount.getMonthCount());
    } else {
      activityAccountEntity.setMonthCount(raffleActivityAccountMonth.getMonthCount());
      activityAccountEntity.setMonthCountSurplus(raffleActivityAccountMonth.getMonthCountSurplus());
    }

    return activityAccountEntity;
  }

  @Override
  public Integer queryRaffleActivityAccountPartakeCount(Long activityId, String userId) {
    RaffleActivityAccountPO raffleActivityAccountPO = raffleActivityAccountDao.queryActivityAccountByUserId(
        RaffleActivityAccountPO.builder().userId(userId).activityId(activityId).build());
    return raffleActivityAccountPO.getTotalCount() - raffleActivityAccountPO.getTotalCountSurplus();
  }

  @Override
  public void doSaveCreditPayOrder(CreateQuotaOrderAggregate createQuotaOrderAggregate) {
    // 订单对象
    RaffleActivityOrderEntity activityOrderEntity = createQuotaOrderAggregate.getActivityOrderEntity();
    RaffleActivityOrderPO raffleActivityOrder = new RaffleActivityOrderPO();
    raffleActivityOrder.setUserId(activityOrderEntity.getUserId());
    raffleActivityOrder.setSku(activityOrderEntity.getSku());
    raffleActivityOrder.setActivityId(activityOrderEntity.getActivityId());
    raffleActivityOrder.setActivityName(activityOrderEntity.getActivityName());
    raffleActivityOrder.setStrategyId(activityOrderEntity.getStrategyId());
    raffleActivityOrder.setOrderId(activityOrderEntity.getOrderId());
    raffleActivityOrder.setOrderTime(activityOrderEntity.getOrderTime());
    raffleActivityOrder.setTotalCount(activityOrderEntity.getTotalCount());
    raffleActivityOrder.setDayCount(activityOrderEntity.getDayCount());
    raffleActivityOrder.setMonthCount(activityOrderEntity.getMonthCount());
    raffleActivityOrder.setTotalCount(createQuotaOrderAggregate.getTotalCount());
    raffleActivityOrder.setDayCount(createQuotaOrderAggregate.getDayCount());
    raffleActivityOrder.setMonthCount(createQuotaOrderAggregate.getMonthCount());
    raffleActivityOrder.setState(activityOrderEntity.getState().getCode());
    raffleActivityOrder.setOutBusinessNo(activityOrderEntity.getOutBusinessNo());


    String userId = createQuotaOrderAggregate.getUserId();
    dbRouter.doRouter(userId);
    transactionTemplate.execute(status -> {
      try {
        raffleActivityOrderDao.insert(raffleActivityOrder);
        return 1;
      } catch (DuplicateKeyException e) {
        status.setRollbackOnly();
        log.error("写入订单记录，唯一索引冲突 userId: {} activityId: {} sku: {}",
            activityOrderEntity.getUserId(), activityOrderEntity.getActivityId(),
            activityOrderEntity.getSku(), e);
        throw new AppException(ResponseCode.INDEX_DUP.getCode());
      } finally {
        dbRouter.clear();
      }
    });




  }

  @Override
  public void updateOrder(DeliveryOrderEntity deliveryOrderEntity) {
    RLock lock = redisService.getLock(Constants.RedisKey.ACTIVITY_ACCOUNT_UPDATE_LOCK + deliveryOrderEntity.getUserId());
    try {
      lock.lock(3, TimeUnit.SECONDS);
      // 查询订单
      RaffleActivityOrderPO raffleActivityOrderReq = new RaffleActivityOrderPO();
      raffleActivityOrderReq.setUserId(deliveryOrderEntity.getUserId());
      raffleActivityOrderReq.setOutBusinessNo(deliveryOrderEntity.getOutBusinessNo());
      RaffleActivityOrderPO raffleActivityOrderRes = raffleActivityOrderDao.queryRaffleActivityOrder(raffleActivityOrderReq);

      // 账户对象 - 总
      RaffleActivityAccountPO raffleActivityAccount = new RaffleActivityAccountPO();
      raffleActivityAccount.setUserId(raffleActivityOrderRes.getUserId());
      raffleActivityAccount.setActivityId(raffleActivityOrderRes.getActivityId());
      raffleActivityAccount.setTotalCount(raffleActivityOrderRes.getTotalCount());
      raffleActivityAccount.setTotalCountSurplus(raffleActivityOrderRes.getTotalCount());
      raffleActivityAccount.setDayCount(raffleActivityOrderRes.getDayCount());
      raffleActivityAccount.setDayCountSurplus(raffleActivityOrderRes.getDayCount());
      raffleActivityAccount.setMonthCount(raffleActivityOrderRes.getMonthCount());
      raffleActivityAccount.setMonthCountSurplus(raffleActivityOrderRes.getMonthCount());

      // 账户对象 - 月
      RaffleActivityAccountMonthPO raffleActivityAccountMonth = new RaffleActivityAccountMonthPO();
      raffleActivityAccountMonth.setUserId(raffleActivityOrderRes.getUserId());
      raffleActivityAccountMonth.setActivityId(raffleActivityOrderRes.getActivityId());
      raffleActivityAccountMonth.setMonth(raffleActivityAccountMonth.currentMonth());
      raffleActivityAccountMonth.setMonthCount(raffleActivityOrderRes.getMonthCount());
      raffleActivityAccountMonth.setMonthCountSurplus(raffleActivityOrderRes.getMonthCount());

      // 账户对象 - 日
      RaffleActivityAccountDayPO raffleActivityAccountDay = new RaffleActivityAccountDayPO();
      raffleActivityAccountDay.setUserId(raffleActivityOrderRes.getUserId());
      raffleActivityAccountDay.setActivityId(raffleActivityOrderRes.getActivityId());
      raffleActivityAccountDay.setDay(raffleActivityAccountDay.currentDay());
      raffleActivityAccountDay.setDayCount(raffleActivityOrderRes.getDayCount());
      raffleActivityAccountDay.setDayCountSurplus(raffleActivityOrderRes.getDayCount());


      dbRouter.doRouter(deliveryOrderEntity.getUserId());
      // 编程式事务
      transactionTemplate.execute(status -> {
        try {
          // 1. 更新订单
          int updateCount = raffleActivityOrderDao.updateOrderCompleted(raffleActivityOrderReq);
          if (1 != updateCount) {
            status.setRollbackOnly();
            return 1;
          }
          // 2. 更新账户 - 总
          RaffleActivityAccountPO raffleActivityAccountRes = raffleActivityAccountDao.queryAccountByUserId(raffleActivityAccount);
          if (null == raffleActivityAccountRes) {
            raffleActivityAccountDao.insert(raffleActivityAccount);
          } else {
            raffleActivityAccountDao.updateAccountQuota(raffleActivityAccount);
          }
          // 4. 更新账户 - 月
          raffleActivityAccountMonthDao.addAccountQuota(raffleActivityAccountMonth);
          // 5. 更新账户 - 日
          raffleActivityAccountDayDao.addAccountQuota(raffleActivityAccountDay);
          return 1;
        } catch (DuplicateKeyException e) {
          status.setRollbackOnly();
          log.error("更新订单记录，完成态，唯一索引冲突 userId: {} outBusinessNo: {}", deliveryOrderEntity.getUserId(), deliveryOrderEntity.getOutBusinessNo(), e);
          throw new AppException(ResponseCode.INDEX_DUP.getCode(), e);
        }
      });


    } catch (Exception e) {
      dbRouter.clear();
      lock.unlock();
    }
  }

  @Override
  public UnpaidActivityOrderEntity queryUnpaidActivityOrder(
      RaffleActivityShopCartEntity skuRechargeEntity) {
    RaffleActivityOrderPO raffleActivityOrderReq = new RaffleActivityOrderPO();
    raffleActivityOrderReq.setUserId(skuRechargeEntity.getUserId());
    raffleActivityOrderReq.setSku(skuRechargeEntity.getSku());
    RaffleActivityOrderPO raffleActivityOrderRes = raffleActivityOrderDao.queryUnpaidActivityOrder(raffleActivityOrderReq);
    if (null == raffleActivityOrderRes) return null;
    return UnpaidActivityOrderEntity.builder()
        .userId(raffleActivityOrderRes.getUserId())
        .orderId(raffleActivityOrderRes.getOrderId())
        .outBusinessNo(raffleActivityOrderRes.getOutBusinessNo())
        .payAmount(raffleActivityOrderRes.getPayAmount())
        .build();
  }

  @Override
  public List<SkuProductEntity> querySkuProductEntityListByActivityId(Long activityId) {
    List<RaffleActivitySkuPO> raffleActivitySkus = raffleActivitySkuDao.queryActivitySkuListByActivityId(activityId);
    List<SkuProductEntity> skuProductEntities = new ArrayList<>(raffleActivitySkus.size());
    for (RaffleActivitySkuPO raffleActivitySku : raffleActivitySkus) {
      RaffleActivityCountPO raffleActivityCount = raffleActivityCountDao.queryRaffleActivityCountByActivityCountId(raffleActivitySku.getActivityCountId());

      SkuProductEntity.ActivityCount activityCount = new SkuProductEntity.ActivityCount();
      activityCount.setTotalCount(raffleActivityCount.getTotalCount());
      activityCount.setMonthCount(raffleActivityCount.getMonthCount());
      activityCount.setDayCount(raffleActivityCount.getDayCount());

      skuProductEntities.add(SkuProductEntity.builder()
          .sku(raffleActivitySku.getSku())
          .activityId(raffleActivitySku.getActivityId())
          .activityCountId(raffleActivitySku.getActivityCountId())
          .stockCount(raffleActivitySku.getStockCount())
          .stockCountSurplus(raffleActivitySku.getStockCountSurplus())
          .productAmount(raffleActivitySku.getProductAmount())
          .activityCount(activityCount)
          .build());

    }
    return skuProductEntities;
  }

  @Override
  public Integer queryRaffleActivityAccountDayPartakeCount(Long activityId, String userId) {
    RaffleActivityAccountDayPO raffleActivityAccountDay = new RaffleActivityAccountDayPO();
    raffleActivityAccountDay.setActivityId(activityId);
    raffleActivityAccountDay.setUserId(userId);
    raffleActivityAccountDay.setDay(raffleActivityAccountDay.currentDay());
    Integer dayPartakeCount = raffleActivityAccountDayDao.queryRaffleActivityAccountDayPartakeCount(raffleActivityAccountDay);
    // 当日未参与抽奖则为0次
    return null == dayPartakeCount ? 0 : dayPartakeCount;
  }

  @Override
  public List<String> claimActivitySkuStockDirtyKeys(int maxClaimCount, String token,
                                                      long deadlineTimeMillis) {
    return redisService.claimDirtyKeys(
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_DIRTY_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_PROCESSING_DEADLINE_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_DEAD_KEY,
        maxClaimCount, token, deadlineTimeMillis);
  }

  @Override
  public ActivitySkuStockTaskStatsVO queryActivitySkuStockTaskStats() {
    List<Long> counts = redisService.queryDirtyTaskStats(
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_DIRTY_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_PROCESSING_DEADLINE_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_RETRY_COUNT_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_DEAD_KEY);

    return new ActivitySkuStockTaskStatsVO(
        counts.get(0),
        counts.get(1),
        counts.get(2),
        counts.get(3),
        counts.get(4));
  }

  @Override
  public void syncActivitySkuStock(List<String> dirtyKeys) {
    if (null == dirtyKeys || dirtyKeys.isEmpty()) return;

    List<RaffleActivitySkuPO> poList = new ArrayList<>(dirtyKeys.size());
    for (String dirtyKey : dirtyKeys) {
      String[] keyParts = dirtyKey.split(Constants.UNDERLINE, 2);
      if (2 != keyParts.length) {
        throw new IllegalArgumentException("非法活动 SKU 库存脏 key: " + dirtyKey);
      }
      String activityId = keyParts[0];
      String sku = keyParts[1];
      String cacheKey = Constants.RedisKey.ACTIVITY_SKU_STOCK_COUNT_KEY + activityId + Constants.UNDERLINE + sku;
      Long stock = redisService.getAtomicLong(cacheKey);
      RaffleActivitySkuPO po = new RaffleActivitySkuPO();
      po.setActivityId(Long.valueOf(activityId));
      po.setStockCount(stock.intValue());
      po.setSku(Long.valueOf(sku));
      poList.add(po);
    }
    raffleActivitySkuDao.asyncActivitySkuStock(poList);
  }

  @Override
  public long ackActivitySkuStockDirtyKeys(String token, List<String> dirtyKeys) {
    return redisService.ackDirtyKeys(
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_PROCESSING_DEADLINE_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_RETRY_COUNT_KEY,
        token, dirtyKeys);
  }

  @Override
  public long recoverExpiredActivitySkuStockDirtyKeys(long currentTimeMillis,
                                                       int maxRecoverCount) {
    return redisService.recoverExpiredDirtyKeys(
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_DIRTY_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_PROCESSING_DEADLINE_KEY,
        currentTimeMillis, maxRecoverCount);
  }

  @Override
  public long rescheduleActivitySkuStockDirtyKeys(String token, List<String> dirtyKeys,
      long retryTimeMillis) {
    return redisService.rescheduleDirtyKeys(
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_PROCESSING_DEADLINE_KEY,
        token,
        dirtyKeys,
        retryTimeMillis);
  }

  @Override
  public List<String> renewDirtyKeyLeases(String token, List<String> dirtyKeys,
      long retryTimeMillis) {
    return redisService.renewDirtyKeyLeases(
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_PROCESSING_DEADLINE_KEY,
        token,
        dirtyKeys,
        retryTimeMillis);
  }

  @Override
  public long incrementActivitySkuStockRetryCount(String token, String dirtyKey) {
    return redisService.incrementRetryCountIfOwned(
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_RETRY_COUNT_KEY,
        token,
        dirtyKey);
  }

  @Override
  public long deadLetterActivitySkuStockDirtyKey(
      String token,
      String dirtyKey,
      String reason,
      long deadTimeMillis) {

    return redisService.deadLetterDirtyKeyIfOwned(
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_DIRTY_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_PROCESSING_DEADLINE_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_DEAD_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_DEAD_REASON_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_DEAD_TIME_KEY,
        token,
        dirtyKey,
        reason,
        deadTimeMillis);
  }

  @Override
  public long replayDeadActivitySkuStockDirtyKey(String dirtyKey) {
    return redisService.replayDeadDirtyKey(
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_DIRTY_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_PROCESSING_OWNER_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_PROCESSING_DEADLINE_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_RETRY_COUNT_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_DEAD_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_DEAD_REASON_KEY,
        Constants.RedisKey.ACTIVITY_SKU_COUNT_QUERY_DEAD_TIME_KEY,
        dirtyKey);
  }

}
