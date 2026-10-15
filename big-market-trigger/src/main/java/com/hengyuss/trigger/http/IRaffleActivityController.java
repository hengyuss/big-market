package com.hengyuss.trigger.http;

import com.hengyuss.api.IRaffleActivityService;
import com.hengyuss.api.dto.ActivityDrawRequestDTO;
import com.hengyuss.api.dto.ActivityDrawResponseDTO;
import com.hengyuss.api.response.Response;
import com.hengyuss.domain.activity.model.entity.UserRaffleOrderEntity;
import com.hengyuss.domain.activity.service.IRaffleActivityPartakeService;
import com.hengyuss.domain.activity.service.armory.IActivityArmory;
import com.hengyuss.domain.award.model.entity.UserAwardRecordEntity;
import com.hengyuss.domain.award.model.valobj.AwardStateVO;
import com.hengyuss.domain.award.service.IAwardService;
import com.hengyuss.domain.strategy.model.entity.RaffleAwardEntity;
import com.hengyuss.domain.strategy.model.entity.RaffleFactorEntity;
import com.hengyuss.domain.strategy.service.IRaffleStrategy;
import com.hengyuss.domain.strategy.service.armory.IStrategyArmory;
import com.hengyuss.types.enums.ResponseCode;
import com.hengyuss.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang.StringUtils;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;
import java.util.Date;

@Slf4j
@RestController()
@CrossOrigin("${app.config.cross-origin}")
@RequestMapping("/api/${app.config.api-version}/raffle/activity/")
public class IRaffleActivityController implements IRaffleActivityService {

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
            log.info("活动抽奖 userId: {}, activityId: {}", userId, activityId);
            if (StringUtils.isEmpty(userId) || null == activityId) {
                throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), ResponseCode.ILLEGAL_PARAMETER.getInfo());
            }
            UserRaffleOrderEntity orderEntity = raffleActivityPartakeService.createOrder(userId, activityId);
            log.info("活动抽奖，创建订单，userId: {} , activityId: {}, orderId: {}", userId, activityId, orderEntity.getOrderId());

            RaffleAwardEntity raffleAwardEntity = raffleStrategy.performRaffle(RaffleFactorEntity.builder()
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
            log.error("活动抽奖失败 userId:{} activityId:{}", request.getUserId(), request.getActivityId(), e);
            return Response.<ActivityDrawResponseDTO>builder()
                    .code(e.getCode())
                    .info(e.getInfo())
                    .build();
        } catch (Exception e) {
            log.error("活动抽奖失败 userId:{} activityId:{}", request.getUserId(), request.getActivityId(), e);
            return Response.<ActivityDrawResponseDTO>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }
}
