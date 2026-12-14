package com.hengyuss.infrastructure.dao.po;

import lombok.Data;

import java.util.Date;

@Data
public class RuleTreePO {
    private Long id;
    private String treeId;
    private String treeName;
    private String treeDesc;
    private String treeRootRuleKey;
    private Date createTime;
    private Date updateTime;
}
