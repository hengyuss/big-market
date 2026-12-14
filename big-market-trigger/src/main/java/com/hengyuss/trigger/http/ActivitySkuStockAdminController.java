package com.hengyuss.trigger.http;

import com.hengyuss.api.dto.ActivitySkuStockReplayRequestDTO;
import com.hengyuss.api.response.Response;
import com.hengyuss.domain.activity.service.IRaffleActivitySkuStock;
import com.hengyuss.types.common.Constants;
import com.hengyuss.types.enums.ResponseCode;
import javax.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 库存回写管理入口。
 *
 * <p>生产环境应由网关完成管理员鉴权，并注入可信的 X-Operator 请求头。</p>
 */
@Slf4j
@RestController
@CrossOrigin("${app.config.cross-origin}")
@RequestMapping("/api/${app.config.api-version}/admin/activity/sku-stock")
@ConditionalOnProperty(
    prefix = "app.config",
    name = "stock-admin-enabled",
    havingValue = "true")
public class ActivitySkuStockAdminController {

    @Resource
    private IRaffleActivitySkuStock skuStock;

    @PostMapping("/dead/replay")
    public Response<Boolean> replayDeadDirtyKey(
        @RequestHeader("X-Operator") String operator,
        @RequestBody ActivitySkuStockReplayRequestDTO request) {

        if (StringUtils.isBlank(operator)
            || null == request
            || null == request.getActivityId()
            || request.getActivityId() <= 0
            || null == request.getSku()
            || request.getSku() <= 0) {

            return Response.<Boolean>builder()
                .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                .info(ResponseCode.ILLEGAL_PARAMETER.getInfo())
                .data(false)
                .build();
        }

        String dirtyKey = request.getActivityId()
            + Constants.UNDERLINE
            + request.getSku();

        try {
            long result = skuStock.replayDeadDirtyKey(dirtyKey);

            log.warn(
                "人工重放活动 SKU 库存死信 operator:{} dirtyKey:{} result:{}",
                operator,
                dirtyKey,
                result);

            if (1L == result) {
                return Response.<Boolean>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info("死信任务已重新放入待处理集合")
                    .data(true)
                    .build();
            }

            if (0L == result) {
                return Response.<Boolean>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info("指定 SKU 不在死信集合中")
                    .data(false)
                    .build();
            }

            if (-1L == result) {
                return Response.<Boolean>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info("指定 SKU 仍处于处理中，拒绝人工重放")
                    .data(false)
                    .build();
            }

            throw new IllegalStateException("未知的死信重放结果: " + result);
        } catch (Exception e) {
            log.error(
                "人工重放活动 SKU 库存死信失败 operator:{} dirtyKey:{}",
                operator,
                dirtyKey,
                e);

            return Response.<Boolean>builder()
                .code(ResponseCode.UN_ERROR.getCode())
                .info(ResponseCode.UN_ERROR.getInfo())
                .data(false)
                .build();
        }
    }
}
