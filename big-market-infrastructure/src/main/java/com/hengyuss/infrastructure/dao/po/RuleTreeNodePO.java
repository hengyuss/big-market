package com.hengyuss.infrastructure.dao.po;

import lombok.Data;

import java.util.Date;

@Data
public class RuleTreeNodePO {
    private Long id;
    private String treeId;
    private String ruleKey;
    private String ruleDesc;
    private String ruleValue;
    private Date createTime;
    private Date updateTime;
}
