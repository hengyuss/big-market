package com.hengyuss.domain.award.service;

import com.hengyuss.domain.award.event.SendAwardMessageEvent;
import com.hengyuss.domain.award.model.aggregate.UserAwardRecordAggregate;
import com.hengyuss.domain.award.model.entity.DistributeAwardEntity;
import com.hengyuss.domain.award.model.entity.TaskEntity;
import com.hengyuss.domain.award.model.entity.UserAwardRecordEntity;
import com.hengyuss.domain.award.model.valobj.TaskStateVO;
import com.hengyuss.domain.award.repository.IAwardRepository;
import com.hengyuss.domain.award.service.distribute.IDistributeAward;
import com.hengyuss.types.event.BaseEvent;
import com.hengyuss.types.exception.AppException;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;

@Service
@Slf4j
public class AwardService implements IAwardService{

    @Resource
    private IAwardRepository awardRepository;

    @Resource
    private SendAwardMessageEvent sendAwardMessageEvent;
    @Resource
    private Map<String, IDistributeAward> awardDistributeAwardMap;

    @Override
    public void saveUserAwardRecord(UserAwardRecordEntity userAwardRecordEntity) {
        SendAwardMessageEvent.SendAwardMessage sendAwardMessage = new SendAwardMessageEvent.SendAwardMessage();
        sendAwardMessage.setAwardTitle(userAwardRecordEntity.getAwardTitle());
        sendAwardMessage.setUserId(userAwardRecordEntity.getUserId());
        sendAwardMessage.setOrderId(userAwardRecordEntity.getOrderId());
        sendAwardMessage.setAwardConfig(userAwardRecordEntity.getAwardConfig());
        sendAwardMessage.setAwardId(userAwardRecordEntity.getAwardId());

        BaseEvent.EventMessage<SendAwardMessageEvent.SendAwardMessage> sendAwardMessageEventMessage = sendAwardMessageEvent.buildEventMessage(sendAwardMessage);


        TaskEntity taskEntity = new TaskEntity();
        taskEntity.setUserId(userAwardRecordEntity.getUserId());
        taskEntity.setTopic(sendAwardMessageEvent.topic());
        taskEntity.setMessageId(sendAwardMessageEventMessage.getId());
        taskEntity.setMessage(sendAwardMessageEventMessage);
        taskEntity.setState(TaskStateVO.create);

        UserAwardRecordAggregate userAwardRecordAggregate = UserAwardRecordAggregate.builder()
                .taskEntity(taskEntity)
                .userAwardRecordEntity(userAwardRecordEntity)
                .build();

        awardRepository.saveUserAwardRecord(userAwardRecordAggregate);


    }

  @Override
  public void distributeAward(DistributeAwardEntity distributeAwardEntity) {
    String awardKey = awardRepository.queryAwardKey(distributeAwardEntity.getAwardId());
    if (null == awardKey){
      log.error("分发奖品不存在 awardKey: {}", awardKey);
      return;
    }
    IDistributeAward distributeAward = awardDistributeAwardMap.get(awardKey);
    if (null == distributeAward){
      log.error("分发奖品对应服务不存在, awardKey: {}", awardKey);
      // throw new AppException("分发奖品对应服务 awardKey: " + awardKey + "不存在");
      return;
    }
    distributeAward.giveOutPrizes(distributeAwardEntity);
  }
}
