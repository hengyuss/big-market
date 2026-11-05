package com.hengyuss.infrastructure.repository;

import cn.bugstack.middleware.db.router.strategy.IDBRouterStrategy;
import com.alibaba.fastjson.JSON;
import com.hengyuss.domain.award.model.aggregate.GiveOutPrizesAggregate;
import com.hengyuss.domain.award.model.aggregate.UserAwardRecordAggregate;
import com.hengyuss.domain.award.model.entity.TaskEntity;
import com.hengyuss.domain.award.model.entity.UserAwardRecordEntity;
import com.hengyuss.domain.award.model.entity.UserCreditAwardEntity;
import com.hengyuss.domain.award.repository.IAwardRepository;
import com.hengyuss.infrastructure.dao.IAwardDao;
import com.hengyuss.infrastructure.dao.ITaskDao;
import com.hengyuss.infrastructure.dao.IUserAwardRecordDao;
import com.hengyuss.infrastructure.dao.IUserCreditAccountDao;
import com.hengyuss.infrastructure.dao.IUserRaffleOrderDao;
import com.hengyuss.infrastructure.dao.po.TaskPO;
import com.hengyuss.infrastructure.dao.po.UserAwardRecordPO;
import com.hengyuss.infrastructure.dao.po.UserCreditAccountPO;
import com.hengyuss.infrastructure.dao.po.UserRaffleOrderPO;
import com.hengyuss.infrastructure.event.EventPublisher;
import com.hengyuss.types.enums.ResponseCode;
import com.hengyuss.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

import javax.annotation.Resource;

@Repository
@Slf4j
public class AwardRepository implements IAwardRepository {


    @Resource
    private ITaskDao taskDao;
    @Resource
    private IUserAwardRecordDao userAwardRecordDao;
    @Resource
    private IDBRouterStrategy dbRouter;
    @Resource
    private TransactionTemplate transactionTemplate;
    @Resource
    private EventPublisher eventPublisher;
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

        TaskPO task = new TaskPO();
        task.setUserId(taskEntity.getUserId());
        task.setTopic(taskEntity.getTopic());
        task.setMessageId(taskEntity.getMessageId());
        task.setMessage(JSON.toJSONString(taskEntity.getMessage()));
        task.setState(taskEntity.getState().getCode());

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
                    taskDao.insert(task);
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
            // 发送消息【在事务外执行，如果失败还有任务补偿】
            eventPublisher.publish(task.getTopic(), task.getMessage());
            // 更新数据库记录，task 任务表
            taskDao.updateTaskSendMessageCompleted(task);
        } catch (Exception e) {
            log.error("写入中奖记录，发送MQ消息失败 userId: {} topic: {}", userId, task.getTopic());
            taskDao.updateTaskSendMessageFail(task);
        }

    }

  @Override
  public String queryAwardConfig(Integer awardId) {
    return awardDao.queryAwardConfigByAwardId(awardId);
  }

  @Override
  public void saveGiveOutPrizesAggregate(GiveOutPrizesAggregate giveOutPrizesAggregate) {
    String userId = giveOutPrizesAggregate.getUserId();
    UserAwardRecordEntity userAwardRecord = giveOutPrizesAggregate.getUserAwardRecord();
    UserCreditAwardEntity userCreditAwardEntity = giveOutPrizesAggregate.getUserCreditAwardEntity();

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
      dbRouter.doRouter(userId);
      transactionTemplate.execute(status -> {
        try {
          int updateAccountCount = userCreditAccountDao.updateAddAmount(userCreditAccountPO);
          if (0 == updateAccountCount) {
            userCreditAccountDao.insert(userCreditAccountPO);
          }

          // 更新奖品记录
          int updateAwardCount = userAwardRecordDao.updateAwardRecordCompletedState(userAwardRecordPO);
          if (0 == updateAwardCount) {
            log.warn("更新中奖记录，重复更新拦截 userId:{} giveOutPrizesAggregate:{}", userId, JSON.toJSONString(giveOutPrizesAggregate));
            status.setRollbackOnly();
          }

          return 1;
        }catch (DuplicateKeyException e){
          status.setRollbackOnly();
          log.error("更新中奖记录,唯一索引冲突 userId: {}", userId, e);
          throw new AppException(ResponseCode.INDEX_DUP.getCode(), e);
        }
      });
    }finally {
      dbRouter.clear();
    }

  }

  @Override
  public String queryAwardKey(Integer awardId) {
      return awardDao.queryAwardKeyByAwardId(awardId);
  }
}
