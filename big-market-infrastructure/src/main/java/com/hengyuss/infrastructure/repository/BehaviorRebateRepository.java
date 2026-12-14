package com.hengyuss.infrastructure.repository;

import cn.bugstack.middleware.db.router.strategy.IDBRouterStrategy;
import com.alibaba.fastjson.JSON;
import com.hengyuss.domain.rebate.model.aggregate.BehaviorRebateAggregate;
import com.hengyuss.domain.rebate.model.entity.BehaviorRebateOrderEntity;
import com.hengyuss.domain.rebate.model.entity.TaskEntity;
import com.hengyuss.domain.rebate.model.valobj.BehaviorTypeVO;
import com.hengyuss.domain.rebate.model.valobj.DailyBehaviorRebateVO;
import com.hengyuss.domain.rebate.repository.IBehaviorRebateRepository;
import com.hengyuss.domain.task.service.ITaskService;
import com.hengyuss.infrastructure.dao.IDailyBehaviorRebateDao;
import com.hengyuss.infrastructure.dao.IUserBehaviorRebateOrderDao;
import com.hengyuss.infrastructure.dao.po.DailyBehaviorRebatePO;
import com.hengyuss.infrastructure.dao.po.UserBehaviorRebateOrderPO;
import com.hengyuss.types.enums.ResponseCode;
import com.hengyuss.types.exception.AppException;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
@Slf4j
public class BehaviorRebateRepository implements IBehaviorRebateRepository {


  @Resource
  private IDailyBehaviorRebateDao dailyBehaviorRebateDao;
  @Resource
  private IUserBehaviorRebateOrderDao userBehaviorRebateOrderDao;
  @Resource
  private IDBRouterStrategy dbRouter;
  @Resource
  private TransactionTemplate transactionTemplate;
  @Resource
  private ITaskService taskService;

  @Override
  public List<DailyBehaviorRebateVO> queryDailyBehaviorRebateConfig(BehaviorTypeVO behaviorTypeVO) {
    List<DailyBehaviorRebatePO> dailyBehaviorRebates = dailyBehaviorRebateDao.queryDailyBehaviorRebateByBehaviorType(
        behaviorTypeVO.getCode());
    List<DailyBehaviorRebateVO> dailyBehaviorRebateVOS = new ArrayList<>(
        dailyBehaviorRebates.size());
    for (DailyBehaviorRebatePO dailyBehaviorRebate : dailyBehaviorRebates) {
      dailyBehaviorRebateVOS.add(DailyBehaviorRebateVO.builder()
          .behaviorType(dailyBehaviorRebate.getBehaviorType())
          .rebateDesc(dailyBehaviorRebate.getRebateDesc())
          .rebateType(dailyBehaviorRebate.getRebateType())
          .rebateConfig(dailyBehaviorRebate.getRebateConfig())
          .build());
    }
    return dailyBehaviorRebateVOS;
  }

  @Override
  public List<BehaviorRebateOrderEntity> queryOrderByOutBusinessNo(String userId,
      String outBusinessNo) {
    UserBehaviorRebateOrderPO userBehaviorRebateOrderPO = new UserBehaviorRebateOrderPO();
    userBehaviorRebateOrderPO.setUserId(userId);
    userBehaviorRebateOrderPO.setOutBusinessNo(outBusinessNo);
    List<UserBehaviorRebateOrderPO> userBehaviorRebateOrderResList = userBehaviorRebateOrderDao.queryOrderByOutBusinessNo(userBehaviorRebateOrderPO);
    List<BehaviorRebateOrderEntity> behaviorRebateOrderEntities = new ArrayList<>(userBehaviorRebateOrderResList.size());
    for (UserBehaviorRebateOrderPO userBehaviorRebateOrder : userBehaviorRebateOrderResList) {
      BehaviorRebateOrderEntity behaviorRebateOrderEntity = BehaviorRebateOrderEntity.builder()
          .userId(userBehaviorRebateOrder.getUserId())
          .orderId(userBehaviorRebateOrder.getOrderId())
          .behaviorType(userBehaviorRebateOrder.getBehaviorType())
          .rebateDesc(userBehaviorRebateOrder.getRebateDesc())
          .rebateType(userBehaviorRebateOrder.getRebateType())
          .rebateConfig(userBehaviorRebateOrder.getRebateConfig())
          .outBusinessNo(userBehaviorRebateOrder.getOutBusinessNo())
          .bizId(userBehaviorRebateOrder.getBizId())
          .build();
      behaviorRebateOrderEntities.add(behaviorRebateOrderEntity);
    }
    return behaviorRebateOrderEntities;

  }

  @Override
  public void saveUserRebateRecord(String userId,
      List<BehaviorRebateAggregate> behaviorRebateAggregates) {
    List<com.hengyuss.domain.task.model.entity.TaskEntity> tasks =
        new ArrayList<>(behaviorRebateAggregates.size());
    try {
      dbRouter.doRouter(userId);
      transactionTemplate.execute(status -> {
        try {
          for (BehaviorRebateAggregate behaviorRebateAggregate : behaviorRebateAggregates) {
            BehaviorRebateOrderEntity behaviorRebateOrderEntity = behaviorRebateAggregate.getBehaviorRebateOrderEntity();
            // 用户行为返利订单对象
            UserBehaviorRebateOrderPO userBehaviorRebateOrder = new UserBehaviorRebateOrderPO();
            userBehaviorRebateOrder.setUserId(behaviorRebateOrderEntity.getUserId());
            userBehaviorRebateOrder.setOrderId(behaviorRebateOrderEntity.getOrderId());
            userBehaviorRebateOrder.setBehaviorType(behaviorRebateOrderEntity.getBehaviorType());
            userBehaviorRebateOrder.setRebateDesc(behaviorRebateOrderEntity.getRebateDesc());
            userBehaviorRebateOrder.setRebateType(behaviorRebateOrderEntity.getRebateType());
            userBehaviorRebateOrder.setRebateConfig(behaviorRebateOrderEntity.getRebateConfig());
            userBehaviorRebateOrder.setOutBusinessNo(behaviorRebateOrderEntity.getOutBusinessNo());
            userBehaviorRebateOrder.setBizId(behaviorRebateOrderEntity.getBizId());
            userBehaviorRebateOrderDao.insert(userBehaviorRebateOrder);

            // 任务对象
            TaskEntity taskEntity = behaviorRebateAggregate.getTaskEntity();
            com.hengyuss.domain.task.model.entity.TaskEntity task =
                new com.hengyuss.domain.task.model.entity.TaskEntity();
            task.setUserId(taskEntity.getUserId());
            task.setTopic(taskEntity.getTopic());
            task.setMessageId(taskEntity.getMessageId());
            task.setMessage(JSON.toJSONString(taskEntity.getMessage()));
            taskService.createClaimedTask(task);
            tasks.add(task);
          }
          return 1;
        } catch (DuplicateKeyException e) {
          status.setRollbackOnly();
          log.error("写入返利记录，唯一索引冲突 userId: {}", userId, e);
          throw new AppException(ResponseCode.INDEX_DUP.getCode(), e);
        }
      });
    } finally {
      dbRouter.clear();
    }

    // 事务提交后逐条尝试即时派发；异常任务由定时任务继续补偿。
    for (com.hengyuss.domain.task.model.entity.TaskEntity task : tasks) {
      try {
        taskService.publishClaimedTask(task);
      } catch (Exception e) {
        log.error(
            "写入返利记录，即时派发MQ任务异常，等待定时补偿 userId:{} taskId:{} messageId:{} topic:{}",
            userId,
            task.getId(),
            task.getMessageId(),
            task.getTopic(),
            e);
      }
    }

  }
}
