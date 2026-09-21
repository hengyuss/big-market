package com.hengyuss.infrastructure.dao;

import com.hengyuss.infrastructure.dao.po.RuleTreePO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface IRuleTreeDao {

    RuleTreePO queryRuleTreeByTreeId(String treeId);
}
