package com.hengyuss.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 用户积分账户持久化对象，对应表 user_credit_account。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class UserCreditAccountPO {

    /** 自增ID */
    private Long id;

    /** 用户ID */
    private String userId;

    /** 总积分 */
    private BigDecimal totalAmount;

    /** 可用积分 */
    private BigDecimal availableAmount;

    /** 账户状态：open-可用、close-冻结 */
    private String accountStatus = "open";

    /** 创建时间 */
    private Date createTime;

    /** 更新时间 */
    private Date updateTime;

}
