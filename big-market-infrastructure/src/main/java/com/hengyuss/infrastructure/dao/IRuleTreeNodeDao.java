package com.hengyuss.infrastructure.dao;

import com.hengyuss.infrastructure.dao.po.RuleTreeNodePO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface IRuleTreeNodeDao {
    List<RuleTreeNodePO> queryRuleNodeByTreeId(String treeId);

  List<RuleTreeNodePO> queryRuleLocks(String[] treeIds);
}
