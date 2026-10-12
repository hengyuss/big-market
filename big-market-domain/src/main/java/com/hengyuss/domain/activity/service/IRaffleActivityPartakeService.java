package com.hengyuss.domain.activity.service;

import com.hengyuss.domain.activity.model.entity.PartakeRaffleActivityEntity;
import com.hengyuss.domain.activity.model.entity.UserRaffleOrderEntity;

public interface IRaffleActivityPartakeService {


    UserRaffleOrderEntity createOrder(PartakeRaffleActivityEntity partakeRaffleActivityEntity);
}
