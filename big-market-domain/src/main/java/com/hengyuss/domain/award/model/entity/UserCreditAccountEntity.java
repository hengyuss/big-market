package com.hengyuss.domain.award.model.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * 用户积分账户领域实体。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class UserCreditAccountEntity {

    /** 用户ID */
    private String userId;

    /** 总积分 */
    private BigDecimal totalAmount;

    /** 可用积分 */
    private BigDecimal availableAmount;

    /** 账户状态：open-可用、close-冻结 */
    private String accountStatus;

}
