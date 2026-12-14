package com.hengyuss.infrastructure.dao;

import com.hengyuss.infrastructure.dao.po.RuleTreeNodeLinePO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface IRuleTreeNodeLineDao {
    List<RuleTreeNodeLinePO> queryRuleNodeLineByTreeId(String treeId);
}
