package com.hengyuss.domain.activity.model.valobj;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum UserRaffleOrderStateVO {

    CREATE("create", "创建"),
    USED("used", "已使用"),
    CANCEL("cancel", "作废"),
    ;
    private final String code;
    private final String desc;
}
