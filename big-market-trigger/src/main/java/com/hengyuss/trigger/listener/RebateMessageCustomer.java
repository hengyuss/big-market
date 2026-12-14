package com.hengyuss.trigger.listener;


import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.TypeReference;
import com.hengyuss.domain.activity.model.entity.RaffleActivityShopCartEntity;
import com.hengyuss.domain.activity.service.IRaffleActivityCountQuotaService;
import com.hengyuss.domain.rebate.event.SendRebateMessageEvent;
import com.hengyuss.domain.rebate.event.SendRebateMessageEvent.RebateMessage;
import com.hengyuss.domain.rebate.model.valobj.RebateTypeVO;
import com.hengyuss.types.enums.ResponseCode;
import com.hengyuss.types.event.BaseEvent;
import com.hengyuss.types.event.BaseEvent.EventMessage;
import com.hengyuss.types.exception.AppException;
import javax.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.Queue;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@ConditionalOnProperty(
    prefix = "app.config",
    name = "non-award-consumers-enabled",
    havingValue = "true",
    matchIfMissing = true
)
public class RebateMessageCustomer {


  @Value("${spring.rabbitmq.topic.send_rebate}")
  private String topic;
  @Resource
  private IRaffleActivityCountQuotaService  raffleActivityCountQuotaService;

  @RabbitListener(queues = "${spring.rabbitmq.topic.send_rebate}")
  public void listener(String message){
    try{
      log.info("监听用户行为返利消息 topic: {} message: {}", topic, message);

        BaseEvent.EventMessage<SendRebateMessageEvent.RebateMessage> eventMessage = JSON.parseObject(message, new TypeReference<BaseEvent.EventMessage<SendRebateMessageEvent.RebateMessage>>() {
        }.getType());
      RebateMessage rebateMessage = eventMessage.getData();
      if (!RebateTypeVO.SKU.getCode().equals(rebateMessage.getRebateType())) {
        log.info("监听用户行为返利消息 - 非sku奖励暂时不处理 topic: {} message: {}", topic, message);
        return;
      }
      RaffleActivityShopCartEntity skuRechargeEntity = new RaffleActivityShopCartEntity();
      skuRechargeEntity.setUserId(rebateMessage.getUserId());
      skuRechargeEntity.setSku(Long.valueOf(rebateMessage.getRebateConfig()));
      skuRechargeEntity.setOutBusinessNo(rebateMessage.getBizId());
      raffleActivityCountQuotaService.createOrder(skuRechargeEntity);
    } catch (AppException e) {
      if (ResponseCode.INDEX_DUP.getCode().equals(e.getCode())) {
        log.warn("监听用户行为返利消息，消费重复 topic: {} message: {}", topic, message, e);
        return;
      }
      // 其他异常继续抛出，经过有限重试后进入死信队列
      log.error("返利消息消费失败 topic: {} message: {}", topic, message, e);
      throw e;
    } catch (Exception e) {
      log.error("监听用户行为返利消息，消费失败 topic: {} message: {}", topic, message, e);
      throw e;
    }
  }
}
