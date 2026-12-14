package com.hengyuss.api;

import com.hengyuss.api.dto.ActivityDrawRequestDTO;
import com.hengyuss.api.dto.ActivityDrawResponseDTO;
import com.hengyuss.api.dto.SkuProductResponseDTO;
import com.hengyuss.api.dto.SkuProductShopCartRequestDTO;
import com.hengyuss.api.dto.UserActivityAccountRequestDTO;
import com.hengyuss.api.dto.UserActivityAccountResponseDTO;
import com.hengyuss.api.response.Response;
import java.math.BigDecimal;
import java.util.List;

public interface IRaffleActivityService {


    Response<Boolean> armory(Long activityId);


    Response<ActivityDrawResponseDTO> draw(ActivityDrawRequestDTO request);

    Response<Boolean> calendarSignRebate(String userId);

    Response<Boolean>  isCalendarSignRebate(String userId);

    Response<UserActivityAccountResponseDTO> queryUserActivityAccount(UserActivityAccountRequestDTO requestDTO);

    Response<List<SkuProductResponseDTO>> querySkuProductListByActivityId(Long activityId);

    Response<BigDecimal> queryUserCreditAccount(String userId);

    Response<Boolean> creditPayExchangeSku(SkuProductShopCartRequestDTO request);


}
