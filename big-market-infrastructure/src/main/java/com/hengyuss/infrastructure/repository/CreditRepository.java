package com.hengyuss.infrastructure.repository;

import cn.bugstack.middleware.db.router.strategy.IDBRouterStrategy;
import com.alibaba.fastjson.JSON;
import com.hengyuss.domain.credit.model.aggregate.TradeAggregate;
import com.hengyuss.domain.credit.model.entity.CreditAccountEntity;
import com.hengyuss.domain.credit.model.entity.CreditOrderEntity;
import com.hengyuss.domain.credit.model.entity.TaskEntity;
import com.hengyuss.domain.credit.repository.ICreditRepository;
import com.hengyuss.domain.task.service.ITaskService;
import com.hengyuss.infrastructure.dao.IUserCreditAccountDao;
import com.hengyuss.infrastructure.dao.IUserCreditOrderDao;
import com.hengyuss.infrastructure.dao.po.UserCreditAccountPO;
import com.hengyuss.infrastructure.dao.po.UserCreditOrderPO;
import com.hengyuss.infrastructure.redis.IRedisService;
import com.hengyuss.types.common.Constants;
import com.hengyuss.types.enums.ResponseCode;
import com.hengyuss.types.exception.AppException;
import java.util.concurrent.TimeUnit;
import javax.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Repository
public class CreditRepository implements ICreditRepository {

  @Resource
  private IRedisService redisService;
  @Resource
  private IUserCreditAccountDao userCreditAccountDao;
  @Resource
  private IUserCreditOrderDao userCreditOrderDao;
  @Resource
  private IDBRouterStrategy dbRouter;
  @Resource
  private TransactionTemplate transactionTemplate;
  @Resource
  private ITaskService taskService;

  @Override
  public void saveUserCreditTradeOrder(TradeAggregate tradeAggregate) {

    String userId = tradeAggregate.getUserId();
    CreditAccountEntity creditAccountEntity = tradeAggregate.getCreditAccountEntity();
    CreditOrderEntity creditOrderEntity = tradeAggregate.getCreditOrderEntity();
    TaskEntity taskEntity = tradeAggregate.getTaskEntity();

    // 积分账户
    UserCreditAccountPO userCreditAccountReq = new UserCreditAccountPO();
    userCreditAccountReq.setUserId(userId);
    userCreditAccountReq.setTotalAmount(creditAccountEntity.getAdjustAmount());
    // 知识；仓储往上有业务语义，仓储往下到 dao 操作是没有业务语义的。所以不用在乎这块使用的字段名称，直接用持久化对象即可。
    userCreditAccountReq.setAvailableAmount(creditAccountEntity.getAdjustAmount());

    // 积分订单
    UserCreditOrderPO userCreditOrderReq = new UserCreditOrderPO();
    userCreditOrderReq.setUserId(creditOrderEntity.getUserId());
    userCreditOrderReq.setOrderId(creditOrderEntity.getOrderId());
    userCreditOrderReq.setTradeName(creditOrderEntity.getTradeName().getName());
    userCreditOrderReq.setTradeType(creditOrderEntity.getTradeType().getCode());
    userCreditOrderReq.setTradeAmount(creditOrderEntity.getTradeAmount());
    userCreditOrderReq.setOutBusinessNo(creditOrderEntity.getOutBusinessNo());


    com.hengyuss.domain.task.model.entity.TaskEntity task =
        new com.hengyuss.domain.task.model.entity.TaskEntity();
    task.setUserId(taskEntity.getUserId());
    task.setTopic(taskEntity.getTopic());
    task.setMessageId(taskEntity.getMessageId());
    task.setMessage(JSON.toJSONString(taskEntity.getMessage()));

    RLock lock = redisService.getLock(
        Constants.RedisKey.USER_CREDIT_ACCOUNT_LOCK + userId + Constants.UNDERLINE + creditOrderEntity.getOutBusinessNo());
    try {
      lock.lock(3, TimeUnit.SECONDS);
      dbRouter.doRouter(userId);
      // 编程式事务
      transactionTemplate.execute(status -> {
        try {
          // 1. 保存账户积分
          UserCreditAccountPO userCreditAccount = userCreditAccountDao.queryUserCreditAccount(userCreditAccountReq);
          if (null == userCreditAccount) {
            userCreditAccountDao.insert(userCreditAccountReq);
          } else {
            userCreditAccountDao.updateAddAmount(userCreditAccountReq);
          }
          // 2. 保存账户订单
          userCreditOrderDao.insert(userCreditOrderReq);

          taskService.createClaimedTask(task);
        } catch (DuplicateKeyException e) {
          status.setRollbackOnly();
          log.error("调整账户积分额度异常，唯一索引冲突 userId:{} orderId:{}", userId, creditOrderEntity.getOrderId(), e);
          throw new AppException(ResponseCode.INDEX_DUP.getCode(), e);
        } catch (Exception e) {
          status.setRollbackOnly();
          log.error("调整账户积分额度失败 userId:{} orderId:{}", userId, creditOrderEntity.getOrderId(), e);
          throw new AppException(
              ResponseCode.UN_ERROR.getCode(),
              "调整账户积分额度失败",
              e);
        }
        return 1;
      });
    } finally {
      dbRouter.clear();
      lock.unlock();
    }
    try {
      // 业务事务提交后尝试即时派发；异常时由 task 定时任务继续补偿。
      taskService.publishClaimedTask(task);
    } catch (Exception e) {
      log.error(
          "调整账户积分记录，即时派发MQ任务异常，等待定时补偿 userId:{} taskId:{} messageId:{} topic:{}",
          userId,
          task.getId(),
          task.getMessageId(),
          task.getTopic(),
          e);
    }

  }

  @Override
  public CreditAccountEntity queryUserCreditAccount(String userId) {
    UserCreditAccountPO userCreditAccountReq = new UserCreditAccountPO();
    userCreditAccountReq.setUserId(userId);
    try {
      dbRouter.doRouter(userId);
      UserCreditAccountPO userCreditAccount = userCreditAccountDao.queryUserCreditAccount(userCreditAccountReq);
      return CreditAccountEntity.builder().userId(userId).adjustAmount(userCreditAccount.getAvailableAmount()).build();
    } finally {
      dbRouter.clear();
    }
  }
}
