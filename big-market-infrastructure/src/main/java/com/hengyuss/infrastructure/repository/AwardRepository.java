package com.hengyuss.infrastructure.repository;

import cn.bugstack.middleware.db.router.strategy.IDBRouterStrategy;
import com.alibaba.fastjson.JSON;
import com.hengyuss.domain.award.model.aggregate.GiveOutPrizesAggregate;
import com.hengyuss.domain.award.model.aggregate.UserAwardRecordAggregate;
import com.hengyuss.domain.award.model.entity.TaskEntity;
import com.hengyuss.domain.award.model.entity.UserAwardRecordEntity;
import com.hengyuss.domain.award.model.entity.UserCreditAwardEntity;
import com.hengyuss.domain.award.repository.IAwardRepository;
import com.hengyuss.domain.task.service.ITaskService;
import com.hengyuss.infrastructure.dao.IAwardDao;
import com.hengyuss.infrastructure.dao.IUserAwardRecordDao;
import com.hengyuss.infrastructure.dao.IUserCreditAccountDao;
import com.hengyuss.infrastructure.dao.IUserRaffleOrderDao;
import com.hengyuss.infrastructure.dao.po.UserAwardRecordPO;
import com.hengyuss.infrastructure.dao.po.UserCreditAccountPO;
import com.hengyuss.infrastructure.dao.po.UserRaffleOrderPO;
import com.hengyuss.types.enums.ResponseCode;
import com.hengyuss.types.exception.AppException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

import javax.annotation.Resource;

@Repository
@Slf4j
public class AwardRepository implements IAwardRepository {

    private static final String AWARD_STATE_COMPLETED = "completed";


    @Resource
    private IUserAwardRecordDao userAwardRecordDao;
    @Resource
    private IDBRouterStrategy dbRouter;
    @Resource
    private TransactionTemplate transactionTemplate;
    @Resource
    private ITaskService taskService;
    @Resource
    private IUserRaffleOrderDao userRaffleOrderDao;
    @Resource
    private IAwardDao awardDao;
    @Resource
    private IUserAwardRecordDao userRecordDao;
    @Resource
    private IUserCreditAccountDao userCreditAccountDao;


    @Override
    public void saveUserAwardRecord(UserAwardRecordAggregate userAwardRecordAggregate) {
        UserAwardRecordEntity userAwardRecordEntity = userAwardRecordAggregate.getUserAwardRecordEntity();
        TaskEntity taskEntity = userAwardRecordAggregate.getTaskEntity();
        String userId = userAwardRecordEntity.getUserId();
        Long activityId = userAwardRecordEntity.getActivityId();
        Integer awardId = userAwardRecordEntity.getAwardId();

        UserAwardRecordPO userAwardRecord = new UserAwardRecordPO();
        userAwardRecord.setUserId(userAwardRecordEntity.getUserId());
        userAwardRecord.setActivityId(userAwardRecordEntity.getActivityId());
        userAwardRecord.setStrategyId(userAwardRecordEntity.getStrategyId());
        userAwardRecord.setOrderId(userAwardRecordEntity.getOrderId());
        userAwardRecord.setAwardId(userAwardRecordEntity.getAwardId());
        userAwardRecord.setAwardTitle(userAwardRecordEntity.getAwardTitle());
        userAwardRecord.setAwardTime(userAwardRecordEntity.getAwardTime());
        userAwardRecord.setAwardState(userAwardRecordEntity.getAwardState().getCode());

        com.hengyuss.domain.task.model.entity.TaskEntity task =
            new com.hengyuss.domain.task.model.entity.TaskEntity();
        task.setUserId(taskEntity.getUserId());
        task.setTopic(taskEntity.getTopic());
        task.setMessageId(taskEntity.getMessageId());
        task.setMessage(JSON.toJSONString(taskEntity.getMessage()));

        UserRaffleOrderPO userRaffleOrderReq = new UserRaffleOrderPO();
        userRaffleOrderReq.setUserId(userAwardRecordEntity.getUserId());
        userRaffleOrderReq.setOrderId(userAwardRecordEntity.getOrderId());

        try {
            dbRouter.doRouter(userId);
            transactionTemplate.execute(status -> {
                try {
                    // 写入记录
                    userAwardRecordDao.insert(userAwardRecord);
                    // 写入任务
                    // 与业务数据在同一事务中直接写成 processing，省掉提交后的认领事务。
                    taskService.createClaimedTask(task);
                    int count = userRaffleOrderDao.updateUserRaffleOrderStateUsed(userRaffleOrderReq);
                    if (1 != count){
                        status.setRollbackOnly();
                        log.error("写入中奖记录，用户抽奖单已使用过，不可重复抽奖 userId: {} activityId: {} awardId: {}", userId, activityId, awardId);
                        throw new AppException(ResponseCode.ACTIVITY_ORDER_ERROR.getCode(), ResponseCode.ACTIVITY_ORDER_ERROR.getInfo());
                    }
                    return 1;
                } catch (DuplicateKeyException e) {
                    status.setRollbackOnly();
                    log.error("写入中奖记录，唯一索引冲突 userId: {} activityId: {} awardId: {}", userId, activityId, awardId, e);
                    throw new AppException(ResponseCode.INDEX_DUP.getCode(), e);
                }
            });
        } finally {
            dbRouter.clear();
        }

        try {
            // 业务事务提交后尝试即时派发；异常时由 task 定时任务继续补偿。
            taskService.publishClaimedTask(task);
        } catch (Exception e) {
            log.error(
                "写入中奖记录，即时派发MQ任务异常，等待定时补偿 userId:{} taskId:{} messageId:{} topic:{}",
                userId,
                task.getId(),
                task.getMessageId(),
                task.getTopic(),
                e);
        }

    }

  @Override
  public String queryAwardConfig(Integer awardId) {
    return awardDao.queryAwardConfigByAwardId(awardId);
  }

  @Override
  public void saveGiveOutPrizesAggregate(GiveOutPrizesAggregate giveOutPrizesAggregate) {
    String userId = giveOutPrizesAggregate.getUserId();
    try {
      dbRouter.doRouter(userId);
      transactionTemplate.execute(status -> {
        persistGiveOutPrizesAggregate(giveOutPrizesAggregate);
        return null;
      });
    }finally {
      dbRouter.clear();
    }
  }

  @Override
  public void saveGiveOutPrizesAggregateBatch(
      List<GiveOutPrizesAggregate> giveOutPrizesAggregates) {
    if (null == giveOutPrizesAggregates || giveOutPrizesAggregates.isEmpty()) {
      return;
    }

    Map<Integer, List<GiveOutPrizesAggregate>> aggregatesByDatabase =
        new TreeMap<>();
    for (GiveOutPrizesAggregate giveOutPrizesAggregate
        : giveOutPrizesAggregates) {
      int databaseIndex = databaseIndex(giveOutPrizesAggregate.getUserId());
      aggregatesByDatabase
          .computeIfAbsent(databaseIndex, key -> new ArrayList<>())
          .add(giveOutPrizesAggregate);
    }

    Comparator<GiveOutPrizesAggregate> lockOrder =
        Comparator.comparing(GiveOutPrizesAggregate::getUserId)
            .thenComparing(
                aggregate -> aggregate.getUserAwardRecord().getOrderId());

    for (Map.Entry<Integer, List<GiveOutPrizesAggregate>> entry
        : aggregatesByDatabase.entrySet()) {
      List<GiveOutPrizesAggregate> databaseAggregates = entry.getValue();
      databaseAggregates.sort(lockOrder);

      try {
        // DataSourceTransactionManager在回调执行前取得连接，因此必须先选定数据库。
        dbRouter.setDBKey(entry.getKey());
        transactionTemplate.execute(status -> {
          for (GiveOutPrizesAggregate giveOutPrizesAggregate
              : databaseAggregates) {
            // 同一事务固定在同一数据库内；这里仅继续选择该用户对应的分表。
            dbRouter.doRouter(giveOutPrizesAggregate.getUserId());
            persistGiveOutPrizesAggregate(giveOutPrizesAggregate);
          }
          return null;
        });
      } finally {
        dbRouter.clear();
      }
    }
  }

  private void persistGiveOutPrizesAggregate(
      GiveOutPrizesAggregate giveOutPrizesAggregate) {
    String userId = giveOutPrizesAggregate.getUserId();
    UserAwardRecordEntity userAwardRecord =
        giveOutPrizesAggregate.getUserAwardRecord();
    UserCreditAwardEntity userCreditAwardEntity =
        giveOutPrizesAggregate.getUserCreditAwardEntity();

    UserAwardRecordPO userAwardRecordPO = new UserAwardRecordPO();
    userAwardRecordPO.setUserId(userId);
    userAwardRecordPO.setOrderId(userAwardRecord.getOrderId());
    userAwardRecordPO.setAwardState(userAwardRecord.getAwardState().getCode());

    UserCreditAccountPO userCreditAccountPO = new UserCreditAccountPO();
    userCreditAccountPO.setUserId(userId);
    userCreditAccountPO.setTotalAmount(userCreditAwardEntity.getCreditAmount());
    userCreditAccountPO.setAvailableAmount(userCreditAwardEntity.getCreditAmount());
    userCreditAccountPO.setAccountStatus("open");

    try {
      // 先通过 create -> completed 条件更新取得本次发奖执行权。
      int updateAwardCount =
          userAwardRecordDao.updateAwardRecordCompletedState(userAwardRecordPO);
      if (0 == updateAwardCount) {
        UserAwardRecordPO existingRecord =
            userAwardRecordDao.queryByOrderId(userAwardRecordPO);

        if (null == existingRecord) {
          throw new AppException(
              "AWARD_RECORD_NOT_FOUND",
              "发奖记录不存在，userId:"
                  + userId
                  + " orderId:"
                  + userAwardRecord.getOrderId());
        }

        if (AWARD_STATE_COMPLETED.equals(existingRecord.getAwardState())) {
          log.info(
              "重复发奖消息已幂等拦截 userId:{} orderId:{}",
              userId,
              userAwardRecord.getOrderId());
          return;
        }

        throw new AppException(
            "AWARD_STATE_INVALID",
            "发奖记录状态异常，userId:"
                + userId
                + " orderId:"
                + userAwardRecord.getOrderId()
                + " state:"
                + existingRecord.getAwardState());
      }

      // 只有取得发奖执行权的首次消费，才允许增加积分。
      int updateAccountCount = userCreditAccountDao.updateAddAmount(userCreditAccountPO);
      if (0 == updateAccountCount) {
        userCreditAccountDao.insert(userCreditAccountPO);
      }
    } catch (DuplicateKeyException e) {
      log.error("更新中奖记录,唯一索引冲突 userId: {}", userId, e);
      throw new AppException(ResponseCode.INDEX_DUP.getCode(), e);
    }
  }

  private int databaseIndex(String userId) {
    int databaseCount = dbRouter.dbCount();
    int tableCount = dbRouter.tbCount();
    int routingSize = databaseCount * tableCount;
    if (databaseCount <= 0 || tableCount <= 0 || routingSize <= 0) {
      throw new IllegalStateException("分库分表数量配置必须大于0");
    }

    int hash = userId.hashCode();
    int routingIndex = (routingSize - 1) & (hash ^ (hash >>> 16));
    return routingIndex / tableCount + 1;
  }

  @Override
  public String queryAwardKey(Integer awardId) {
      return awardDao.queryAwardKeyByAwardId(awardId);
  }
}
