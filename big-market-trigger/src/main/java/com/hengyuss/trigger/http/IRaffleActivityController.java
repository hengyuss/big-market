package com.hengyuss.trigger.http;

import com.alibaba.fastjson2.JSON;
import com.hengyuss.api.IRaffleActivityService;
import com.hengyuss.api.dto.ActivityDrawRequestDTO;
import com.hengyuss.api.dto.ActivityDrawResponseDTO;
import com.hengyuss.api.dto.SkuProductResponseDTO;
import com.hengyuss.api.dto.SkuProductShopCartRequestDTO;
import com.hengyuss.api.dto.UserActivityAccountRequestDTO;
import com.hengyuss.api.dto.UserActivityAccountResponseDTO;
import com.hengyuss.api.response.Response;
import com.hengyuss.domain.activity.model.entity.RaffleActivityAccountEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivityShopCartEntity;
import com.hengyuss.domain.activity.model.entity.SkuProductEntity;
import com.hengyuss.domain.activity.model.entity.UnpaidActivityOrderEntity;
import com.hengyuss.domain.activity.model.entity.UserRaffleOrderEntity;
import com.hengyuss.domain.activity.model.valobj.OrderTradeTypeVO;
import com.hengyuss.domain.activity.service.IRaffleActivityCountQuotaService;
import com.hengyuss.domain.activity.service.IRaffleActivityPartakeService;
import com.hengyuss.domain.activity.service.IRaffleActivitySkuProductService;
import com.hengyuss.domain.activity.service.armory.IActivityArmory;
import com.hengyuss.domain.award.model.entity.UserAwardRecordEntity;
import com.hengyuss.domain.award.model.valobj.AwardStateVO;
import com.hengyuss.domain.award.service.IAwardService;
import com.hengyuss.domain.credit.model.entity.CreditAccountEntity;
import com.hengyuss.domain.credit.model.entity.TradeEntity;
import com.hengyuss.domain.credit.model.valobj.TradeNameVO;
import com.hengyuss.domain.credit.model.valobj.TradeTypeVO;
import com.hengyuss.domain.credit.service.ICreditAdjustService;
import com.hengyuss.domain.rebate.model.entity.BehaviorEntity;
import com.hengyuss.domain.rebate.model.entity.BehaviorRebateOrderEntity;
import com.hengyuss.domain.rebate.model.valobj.BehaviorTypeVO;
import com.hengyuss.domain.rebate.service.IBehaviorRebateService;
import com.hengyuss.domain.strategy.model.entity.RaffleAwardEntity;
import com.hengyuss.domain.strategy.model.entity.RaffleFactorEntity;
import com.hengyuss.domain.strategy.service.IRaffleStrategy;
import com.hengyuss.domain.strategy.service.armory.IStrategyArmory;
import com.hengyuss.types.enums.ResponseCode;
import com.hengyuss.types.exception.AppException;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang.RandomStringUtils;
import org.apache.commons.lang.StringUtils;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;
import java.util.Date;

@Slf4j
@RestController()
@CrossOrigin("${app.config.cross-origin}")
@RequestMapping("/api/${app.config.api-version}/raffle/activity/")
public class IRaffleActivityController implements IRaffleActivityService {

  private final SimpleDateFormat dateFormatDay = new SimpleDateFormat("yyyyMMdd");

  @Resource
  private IActivityArmory activityArmory;

  @Resource
  private IStrategyArmory strategyArmory;

  @Resource
  private IRaffleActivityPartakeService raffleActivityPartakeService;

  @Resource
  private IRaffleStrategy raffleStrategy;

  @Resource
  private IAwardService awardService;

  @Resource
  private IBehaviorRebateService behaviorRebateService;

  @Resource
  private IRaffleActivityCountQuotaService raffleActivityAccountQuotaService;

  @Resource
  private ICreditAdjustService creditAdjustService;

  @Resource
  private IRaffleActivitySkuProductService raffleActivitySkuProductService;

  @GetMapping("armory")
  @Override
  public Response<Boolean> armory(@RequestParam Long activityId) {
    try {
      log.info("活动装配， 数据预热开始 activityId: {}", activityId);
      activityArmory.assembleActivitySkuByActivityId(activityId);
      strategyArmory.assembleLotteryStrategyByActivityId(activityId);

      Response<Boolean> response = Response.<Boolean>builder()
          .code(ResponseCode.SUCCESS.getCode())
          .info(ResponseCode.SUCCESS.getInfo())
          .build();
      log.info("活动装配成功----------- activityId: {}", activityId);
      return response;
    } catch (Exception e) {
      log.error("活动装配，数据预热，失败，activityId: {}", activityId, e);
      return Response.<Boolean>builder()
          .code(ResponseCode.UN_ERROR.getCode())
          .info(ResponseCode.UN_ERROR.getInfo())
          .build();
    }
  }

  @PostMapping("draw")
  @Override
  public Response<ActivityDrawResponseDTO> draw(@RequestBody ActivityDrawRequestDTO request) {
    try {
      String userId = request.getUserId();
      Long activityId = request.getActivityId();
      log.debug("活动抽奖 userId: {}, activityId: {}", userId, activityId);
      if (StringUtils.isEmpty(userId) || null == activityId) {
        throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(),
            ResponseCode.ILLEGAL_PARAMETER.getInfo());
      }
      UserRaffleOrderEntity orderEntity = raffleActivityPartakeService.createOrder(userId,
          activityId);
      log.debug("活动抽奖，创建订单，userId: {} , activityId: {}, orderId: {}", userId, activityId,
          orderEntity.getOrderId());

      RaffleAwardEntity raffleAwardEntity = raffleStrategy.performRaffle(
          RaffleFactorEntity.builder()
              .userId(userId)
              .strategyId(orderEntity.getStrategyId()).build());

      UserAwardRecordEntity userAwardRecord = UserAwardRecordEntity.builder()
          .userId(orderEntity.getUserId())
          .activityId(orderEntity.getActivityId())
          .strategyId(orderEntity.getStrategyId())
          .orderId(orderEntity.getOrderId())
          .awardId(raffleAwardEntity.getAwardId())
          .awardTitle(raffleAwardEntity.getAwardTitle())
          .awardTime(new Date())
          .awardConfig(raffleAwardEntity.getAwardConfig())
          .awardState(AwardStateVO.create)
          .build();
      awardService.saveUserAwardRecord(userAwardRecord);

      return Response.<ActivityDrawResponseDTO>builder()
          .code(ResponseCode.SUCCESS.getCode())
          .info(ResponseCode.SUCCESS.getInfo())
          .data(ActivityDrawResponseDTO.builder()
              .awardId(raffleAwardEntity.getAwardId())
              .awardTitle(raffleAwardEntity.getAwardTitle())
              .awardIndex(raffleAwardEntity.getSort())
              .build())
          .build();
    } catch (AppException e) {
      log.error("活动抽奖失败 userId:{} activityId:{}", request.getUserId(),
          request.getActivityId(), e);
      return Response.<ActivityDrawResponseDTO>builder()
          .code(e.getCode())
          .info(e.getInfo())
          .build();
    } catch (Exception e) {
      log.error("活动抽奖失败 userId:{} activityId:{}", request.getUserId(),
          request.getActivityId(), e);
      return Response.<ActivityDrawResponseDTO>builder()
          .code(ResponseCode.UN_ERROR.getCode())
          .info(ResponseCode.UN_ERROR.getInfo())
          .build();
    }
  }

  @RequestMapping(value = "calendar_sign_rebate", method = RequestMethod.POST)
  @Override
  public Response<Boolean> calendarSignRebate(String userId) {
    try {
      log.info("日历签到返利开始 userId:{}", userId);
      BehaviorEntity behaviorEntity = new BehaviorEntity();
      behaviorEntity.setUserId(userId);
      behaviorEntity.setBehaviorTypeVO(BehaviorTypeVO.SIGN);
      behaviorEntity.setOutBusinessNo(dateFormatDay.format(new Date()));
      List<String> orderIds = behaviorRebateService.createOrder(behaviorEntity);
      log.info("日历签到返利完成 userId:{} orderIds: {}", userId, JSON.toJSONString(orderIds));
      return Response.<Boolean>builder()
          .code(ResponseCode.SUCCESS.getCode())
          .info(ResponseCode.SUCCESS.getInfo())
          .data(true)
          .build();
    } catch (AppException e) {
      log.error("日历签到返利异常 userId:{} ", userId, e);
      return Response.<Boolean>builder()
          .code(e.getCode())
          .info(e.getInfo())
          .build();
    } catch (Exception e) {
      log.error("日历签到返利失败 userId:{}", userId);
      return Response.<Boolean>builder()
          .code(ResponseCode.UN_ERROR.getCode())
          .info(ResponseCode.UN_ERROR.getInfo())
          .data(false)
          .build();
    }
  }

  @RequestMapping(value = "is_calendar_sign_rebate", method = RequestMethod.POST)
  @Override
  public Response<Boolean> isCalendarSignRebate(String userId) {
    try {
      log.info("查询用户是否完成日历签到返利开始 userId:{}", userId);
      String outBusinessNo = dateFormatDay.format(new Date());
      List<BehaviorRebateOrderEntity> behaviorRebateOrderEntities = behaviorRebateService.queryOrderByOutBusinessNo(userId, outBusinessNo);
      log.info("查询用户是否完成日历签到返利完成 userId:{} orders.size:{}", userId, behaviorRebateOrderEntities.size());
      return Response.<Boolean>builder()
          .code(ResponseCode.SUCCESS.getCode())
          .info(ResponseCode.SUCCESS.getInfo())
          .data(!behaviorRebateOrderEntities.isEmpty()) // 只要不为空，则表示已经做了签到
          .build();
    } catch (Exception e) {
      log.error("查询用户是否完成日历签到返利失败 userId:{}", userId, e);
      return Response.<Boolean>builder()
          .code(ResponseCode.UN_ERROR.getCode())
          .info(ResponseCode.UN_ERROR.getInfo())
          .data(false)
          .build();
    }
  }

  @RequestMapping(value = "query_user_activity_account", method = RequestMethod.POST)
  @Override
  public Response<UserActivityAccountResponseDTO> queryUserActivityAccount(@RequestBody UserActivityAccountRequestDTO request) {
    try {
      log.info("查询用户活动账户开始 userId:{} activityId:{}", request.getUserId(), request.getActivityId());
      // 1. 参数校验
      if (org.apache.commons.lang3.StringUtils.isBlank(request.getUserId()) || null == request.getActivityId()) {
        throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), ResponseCode.ILLEGAL_PARAMETER.getInfo());
      }
      RaffleActivityAccountEntity activityAccountEntity = raffleActivityAccountQuotaService.queryActivityAccountEntity(request.getActivityId(), request.getUserId());
      UserActivityAccountResponseDTO userActivityAccountResponseDTO = UserActivityAccountResponseDTO.builder()
          .totalCount(activityAccountEntity.getTotalCount())
          .totalCountSurplus(activityAccountEntity.getTotalCountSurplus())
          .dayCount(activityAccountEntity.getDayCount())
          .dayCountSurplus(activityAccountEntity.getDayCountSurplus())
          .monthCount(activityAccountEntity.getMonthCount())
          .monthCountSurplus(activityAccountEntity.getMonthCountSurplus())
          .build();
      log.info("查询用户活动账户完成 userId:{} activityId:{} dto:{}", request.getUserId(), request.getActivityId(), com.alibaba.fastjson.JSON.toJSONString(userActivityAccountResponseDTO));
      return Response.<UserActivityAccountResponseDTO>builder()
          .code(ResponseCode.SUCCESS.getCode())
          .info(ResponseCode.SUCCESS.getInfo())
          .data(userActivityAccountResponseDTO)
          .build();
    } catch (Exception e) {
      log.error("查询用户活动账户失败 userId:{} activityId:{}", request.getUserId(), request.getActivityId(), e);
      return Response.<UserActivityAccountResponseDTO>builder()
          .code(ResponseCode.UN_ERROR.getCode())
          .info(ResponseCode.UN_ERROR.getInfo())
          .build();
    }
  }

    @RequestMapping(value = "query_sku_product_list_by_activity_id", method = RequestMethod.POST)
    @Override
    public Response<List<SkuProductResponseDTO>> querySkuProductListByActivityId(Long activityId) {
        try {
            log.info("查询sku商品集合开始 activityId:{}", activityId);
            // 1. 参数校验
            if (null == activityId) {
                throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), ResponseCode.ILLEGAL_PARAMETER.getInfo());
            }
            // 2. 查询商品&封装数据
            List<SkuProductEntity> skuProductEntities = raffleActivitySkuProductService.querySkuProductEntityListByActivityId(activityId);
            List<SkuProductResponseDTO> skuProductResponseDTOS = new ArrayList<>(skuProductEntities.size());
            for (SkuProductEntity skuProductEntity : skuProductEntities) {

                SkuProductResponseDTO.ActivityCount activityCount = new SkuProductResponseDTO.ActivityCount();
                activityCount.setTotalCount(skuProductEntity.getActivityCount().getTotalCount());
                activityCount.setMonthCount(skuProductEntity.getActivityCount().getMonthCount());
                activityCount.setDayCount(skuProductEntity.getActivityCount().getDayCount());

                SkuProductResponseDTO skuProductResponseDTO = new SkuProductResponseDTO();
                skuProductResponseDTO.setSku(skuProductEntity.getSku());
                skuProductResponseDTO.setActivityId(skuProductEntity.getActivityId());
                skuProductResponseDTO.setActivityCountId(skuProductEntity.getActivityCountId());
                skuProductResponseDTO.setStockCount(skuProductEntity.getStockCount());
                skuProductResponseDTO.setStockCountSurplus(skuProductEntity.getStockCountSurplus());
                skuProductResponseDTO.setProductAmount(skuProductEntity.getProductAmount());
                skuProductResponseDTO.setActivityCount(activityCount);
                skuProductResponseDTOS.add(skuProductResponseDTO);
            }

            log.info("查询sku商品集合完成 activityId:{} skuProductResponseDTOS:{}", activityId, JSON.toJSONString(skuProductResponseDTOS));
            return Response.<List<SkuProductResponseDTO>>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(skuProductResponseDTOS)
                    .build();
        } catch (Exception e) {
            log.error("查询sku商品集合失败 activityId:{}", activityId, e);
            return Response.<List<SkuProductResponseDTO>>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    @RequestMapping(value = "query_user_credit_account", method = RequestMethod.POST)
    @Override
    public Response<BigDecimal> queryUserCreditAccount(String userId) {
        try {
            log.info("查询用户积分值开始 userId:{}", userId);
            CreditAccountEntity creditAccountEntity = creditAdjustService.queryUserCreditAccount(userId);
            log.info("查询用户积分值完成 userId:{} adjustAmount:{}", userId, creditAccountEntity.getAdjustAmount());
            return Response.<BigDecimal>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(creditAccountEntity.getAdjustAmount())
                    .build();
        } catch (Exception e) {
            log.error("查询用户积分值失败 userId:{}", userId, e);
            return Response.<BigDecimal>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    @RequestMapping(value = "credit_pay_exchange_sku", method = RequestMethod.POST)
    @Override
    public Response<Boolean> creditPayExchangeSku(@RequestBody SkuProductShopCartRequestDTO request) {
        try {
            log.info("积分兑换商品开始 userId:{} sku:{}", request.getUserId(), request.getSku());
            // 1. 创建兑换商品sku订单，outBusinessNo 每次创建出一个单号。
            UnpaidActivityOrderEntity unpaidActivityOrder = raffleActivityAccountQuotaService.createOrder(RaffleActivityShopCartEntity.builder()
                    .userId(request.getUserId())
                    .sku(request.getSku())
                    .outBusinessNo(RandomStringUtils.randomNumeric(12))
                    .orderTradeType(OrderTradeTypeVO.credit_pay_trade)
                    .build());
            log.info("积分兑换商品，创建订单完成 userId:{} sku:{} outBusinessNo:{}", request.getUserId(), request.getSku(), unpaidActivityOrder.getOutBusinessNo());

            // 2.支付兑换商品
            String orderId = creditAdjustService.createOrder(TradeEntity.builder()
                    .userId(unpaidActivityOrder.getUserId())
                    .tradeName(TradeNameVO.CONVERT_SKU)
                    .tradeType(TradeTypeVO.REVERSE)
                    .amount(unpaidActivityOrder.getPayAmount().negate())
                    .outBusinessNo(unpaidActivityOrder.getOutBusinessNo())
                    .build());
            log.info("积分兑换商品，支付订单完成  userId:{} sku:{} orderId:{}", request.getUserId(), request.getSku(), orderId);

            return Response.<Boolean>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(true)
                    .build();
        } catch (Exception e) {
            log.error("积分兑换商品失败 userId:{} sku:{}", request.getUserId(), request.getSku(), e);
            return Response.<Boolean>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .data(false)
                    .build();
        }
    }


}
