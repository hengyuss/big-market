package com.hengyuss.api;

import com.hengyuss.api.dto.ActivityDrawRequestDTO;
import com.hengyuss.api.dto.ActivityDrawResponseDTO;
import com.hengyuss.api.response.Response;

public interface IRaffleActivityService {


    Response<Boolean> armory(Long activityId);


    Response<ActivityDrawResponseDTO> draw(ActivityDrawRequestDTO request);


}
