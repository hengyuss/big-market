package com.hengyuss.domain.activity.service;

import com.hengyuss.domain.activity.repository.IRaffleActivityRepository;
import org.springframework.stereotype.Service;

@Service
public class RaffleActivityService extends AbstractRaffleActivity {

    public RaffleActivityService(IRaffleActivityRepository activityRepository) {
        super(activityRepository);
    }

}
