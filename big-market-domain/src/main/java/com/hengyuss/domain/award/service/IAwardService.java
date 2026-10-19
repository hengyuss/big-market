package com.hengyuss.domain.award.service;

import com.hengyuss.domain.award.model.entity.DistributeAwardEntity;
import com.hengyuss.domain.award.model.entity.UserAwardRecordEntity;

public interface IAwardService {

    void saveUserAwardRecord(UserAwardRecordEntity userAwardRecordEntity);

    void distributeAward(DistributeAwardEntity distributeAwardEntity);

}
