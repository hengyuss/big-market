package com.hengyuss.infrastructure.repository;

import cn.bugstack.middleware.db.router.strategy.IDBRouterStrategy;
import com.alibaba.fastjson.JSON;
import com.hengyuss.domain.credit.model.aggregate.TradeAggregate;
import com.hengyuss.domain.credit.model.entity.CreditAccountEntity;
import com.hengyuss.domain.credit.model.entity.CreditOrderEntity;
import com.hengyuss.domain.credit.model.entity.TaskEntity;
import com.hengyuss.domain.credit.repository.ICreditRepository;
import com.hengyuss.infrastructure.dao.ITaskDao;
import com.hengyuss.infrastructure.dao.IUserCreditAccountDao;
import com.hengyuss.infrastructure.dao.IUserCreditOrderDao;
import com.hengyuss.infrastructure.dao.po.TaskPO;
import com.hengyuss.infrastructure.dao.po.UserCreditAccountPO;
import com.hengyuss.infrastructure.dao.po.UserCreditOrderPO;
import com.hengyuss.infrastructure.event.EventPublisher;
import com.hengyuss.infrastructure.redis.IRedisService;
import com.hengyuss.types.common.Constants;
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
  private ITaskDao taskDao;
  @Resource
  private EventPublisher eventPublisher;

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


    TaskPO task = new TaskPO();
    task.setUserId(taskEntity.getUserId());
    task.setTopic(taskEntity.getTopic());
    task.setMessageId(taskEntity.getMessageId());
    task.setMessage(JSON.toJSONString(taskEntity.getMessage()));
    task.setState(taskEntity.getState().getCode());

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

          taskDao.insert(task);
        } catch (DuplicateKeyException e) {
          status.setRollbackOnly();
          log.error("调整账户积分额度异常，唯一索引冲突 userId:{} orderId:{}", userId, creditOrderEntity.getOrderId(), e);
        } catch (Exception e) {
          status.setRollbackOnly();
          log.error("调整账户积分额度失败 userId:{} orderId:{}", userId, creditOrderEntity.getOrderId(), e);
        }
        return 1;
      });
    } finally {
      dbRouter.clear();
      lock.unlock();
    }
    try {
      // 发送消息【在事务外执行，如果失败还有任务补偿】
      eventPublisher.publish(task.getTopic(), task.getMessage());
      // 更新数据库记录，task 任务表
      taskDao.updateTaskSendMessageCompleted(task);
      log.info("调整账户积分记录，发送MQ消息完成 userId: {} orderId:{} topic: {}", userId, creditOrderEntity.getOrderId(), task.getTopic());
    } catch (Exception e) {
      log.error("调整账户积分记录，发送MQ消息失败 userId: {} topic: {}", userId, task.getTopic());
      taskDao.updateTaskSendMessageFail(task);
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
