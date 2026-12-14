package com.hengyuss.domain.award.service;

import com.hengyuss.domain.award.model.entity.DistributeAwardEntity;
import com.hengyuss.domain.award.model.entity.UserAwardRecordEntity;
import java.util.List;

public interface IAwardService {

    void saveUserAwardRecord(UserAwardRecordEntity userAwardRecordEntity);

    void distributeAward(DistributeAwardEntity distributeAwardEntity);

    void distributeAwardBatch(List<DistributeAwardEntity> distributeAwardEntities);

}
