package com.hengyuss.api;

import com.hengyuss.api.dto.RaffleAwardListRequestDTO;
import com.hengyuss.api.dto.RaffleAwardListResponseDTO;
import com.hengyuss.api.dto.RaffleStrategyRequestDTO;
import com.hengyuss.api.dto.RaffleStrategyResponseDTO;
import com.hengyuss.api.dto.RaffleStrategyRuleWeightRequestDTO;
import com.hengyuss.api.dto.RaffleStrategyRuleWeightResponseDTO;
import com.hengyuss.api.response.Response;

import java.util.List;

public interface IRaffleStrategyService {

    Response<Boolean> strategyArmory(Long strategyId);

    /**
     * 查询抽奖奖品列表配置
     *
     * @param requestDTO 抽奖奖品列表查询请求参数
     * @return 奖品列表数据
     */
    Response<List<RaffleAwardListResponseDTO>> queryRaffleAwardList(RaffleAwardListRequestDTO requestDTO);

    /**
     * 随机抽奖接口
     *
     * @param requestDTO 请求参数
     * @return 抽奖结果
     */
    Response<RaffleStrategyResponseDTO> randomRaffle(RaffleStrategyRequestDTO requestDTO);

    Response<List<RaffleStrategyRuleWeightResponseDTO>> queryRaffleStrategyRuleWeight(RaffleStrategyRuleWeightRequestDTO requestDTO);

}
