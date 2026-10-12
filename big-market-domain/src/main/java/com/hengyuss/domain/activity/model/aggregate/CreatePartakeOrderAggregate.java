package com.hengyuss.domain.activity.model.aggregate;

import com.hengyuss.domain.activity.model.entity.RaffleActivityAccountDayEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivityAccountEntity;
import com.hengyuss.domain.activity.model.entity.RaffleActivityAccountMonthEntity;
import com.hengyuss.domain.activity.model.entity.UserRaffleOrderEntity;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class CreatePartakeOrderAggregate {
    private String userId;

    private Long activityId;

    private RaffleActivityAccountEntity activityAccountEntity;

    private boolean isExistAccountMonth = true;

    private RaffleActivityAccountMonthEntity activityAccountMonthEntity;

    private boolean isExistAccountDay = true;

    private RaffleActivityAccountDayEntity activityAccountDayEntity;

    private UserRaffleOrderEntity userRaffleOrderEntity;
}
