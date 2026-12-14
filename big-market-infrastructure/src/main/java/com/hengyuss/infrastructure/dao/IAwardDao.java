package com.hengyuss.infrastructure.dao;

import com.hengyuss.infrastructure.dao.po.AwardPO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface IAwardDao {
    AwardPO queryByPrimaryId(Long id);

  String queryAwardConfigByAwardId(Integer awardId);

  String queryAwardKeyByAwardId(Integer awardId);
}
