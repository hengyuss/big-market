package com.hengyuss.domain.rebate.service;

import com.hengyuss.domain.rebate.event.SendRebateMessageEvent;
import com.hengyuss.domain.rebate.model.aggregate.BehaviorRebateAggregate;
import com.hengyuss.domain.rebate.model.entity.BehaviorEntity;
import com.hengyuss.domain.rebate.model.entity.BehaviorRebateOrderEntity;
import com.hengyuss.domain.rebate.model.entity.TaskEntity;
import com.hengyuss.domain.rebate.model.valobj.DailyBehaviorRebateVO;
import com.hengyuss.domain.rebate.model.valobj.TaskStateVO;
import com.hengyuss.domain.rebate.repository.IBehaviorRebateRepository;
import com.hengyuss.types.common.Constants;
import com.hengyuss.types.event.BaseEvent;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Resource;
import org.apache.commons.lang3.RandomStringUtils;
import org.springframework.stereotype.Service;

@Service
public class BehaviorRebateService implements IBehaviorRebateService{

  @Resource
  private IBehaviorRebateRepository behaviorRepository;
  @Resource
  private SendRebateMessageEvent sendRebateMessageEvent;

  @Override
  public List<String> createOrder(BehaviorEntity behaviorEntity) {
    List<DailyBehaviorRebateVO> dailyBehaviorRebateVOS = behaviorRepository.queryDailyBehaviorRebateConfig(behaviorEntity.getBehaviorTypeVO());
    if (null == dailyBehaviorRebateVOS || dailyBehaviorRebateVOS.isEmpty()) return new ArrayList<>();

    List<String> orderIds = new ArrayList<>();
    List<BehaviorRebateAggregate> behaviorRebateAggregates = new ArrayList<>();
    for (DailyBehaviorRebateVO dailyBehaviorRebateVO : dailyBehaviorRebateVOS) {
      String bizId  = behaviorEntity.getUserId() + Constants.UNDERLINE + dailyBehaviorRebateVO.getRebateType() + Constants.UNDERLINE + behaviorEntity.getOutBusinessNo();

      BehaviorRebateOrderEntity behaviorRebateOrderEntity = BehaviorRebateOrderEntity.builder()
          .userId(behaviorEntity.getUserId())
          .orderId(RandomStringUtils.randomNumeric(12))
          .behaviorType(dailyBehaviorRebateVO.getBehaviorType())
          .rebateDesc(dailyBehaviorRebateVO.getRebateDesc())
          .rebateType(dailyBehaviorRebateVO.getRebateType())
          .rebateConfig(dailyBehaviorRebateVO.getRebateConfig())
          .outBusinessNo(behaviorEntity.getOutBusinessNo())
          .bizId(bizId)
          .build();
      orderIds.add(behaviorRebateOrderEntity.getOrderId());

      // MQ 消息对象
      SendRebateMessageEvent.RebateMessage rebateMessage = SendRebateMessageEvent.RebateMessage.builder()
          .userId(behaviorEntity.getUserId())
          .rebateType(dailyBehaviorRebateVO.getRebateType())
          .rebateConfig(dailyBehaviorRebateVO.getRebateConfig())
          .bizId(bizId)
          .build();

      // 构建事件消息
      BaseEvent.EventMessage<SendRebateMessageEvent.RebateMessage> rebateMessageEventMessage = sendRebateMessageEvent.buildEventMessage(rebateMessage);

      // 组装任务对象
      TaskEntity taskEntity = new TaskEntity();
      taskEntity.setUserId(behaviorEntity.getUserId());
      taskEntity.setTopic(sendRebateMessageEvent.topic());
      taskEntity.setMessageId(rebateMessageEventMessage.getId());
      taskEntity.setMessage(rebateMessageEventMessage);
      taskEntity.setState(TaskStateVO.create);

      BehaviorRebateAggregate behaviorRebateAggregate = BehaviorRebateAggregate.builder()
          .userId(behaviorEntity.getUserId())
          .behaviorRebateOrderEntity(behaviorRebateOrderEntity)
          .taskEntity(taskEntity)
          .build();

      behaviorRebateAggregates.add(behaviorRebateAggregate);
    }

    behaviorRepository.saveUserRebateRecord(behaviorEntity.getUserId(), behaviorRebateAggregates);
    return orderIds;
  }

  @Override
  public List<BehaviorRebateOrderEntity> queryOrderByOutBusinessNo(String userId,
      String outBusinessNo) {

    return behaviorRepository.queryOrderByOutBusinessNo(userId, outBusinessNo);
  }
}
