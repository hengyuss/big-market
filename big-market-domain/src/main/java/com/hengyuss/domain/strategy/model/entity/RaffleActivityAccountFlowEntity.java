package com.hengyuss.domain.strategy.model.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 抽奖活动账户流水表领域实体。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class RaffleActivityAccountFlowEntity {

    /** 用户ID */
    private String userId;

    /** 活动ID */
    private Long activityId;

    /** 总次数 */
    private Integer totalCount;

    /** 日次数 */
    private Integer dayCount;

    /** 月次数 */
    private Integer monthCount;

    /** 流水ID - 生成的唯一ID */
    private String flowId;

    /** 流水渠道（activity-活动领取、sale-购买、redeem-兑换、free-免费赠送） */
    private String flowChannel;

    /** 业务ID（外部透传，活动ID、订单ID） */
    private String bizId;

}
