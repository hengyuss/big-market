package com.hengyuss.domain.strategy.model.vo;

import com.hengyuss.domain.strategy.service.rule.filter.factory.DefaultLogicFactory;
import com.hengyuss.types.common.Constants;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Arrays;
import java.util.stream.Collectors;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class StrategyRuleModelVo {

    String ruleModels;

    public String[] getCenterRuleModels() {
        return Arrays.stream(ruleModels.split(Constants.SPLIT))
                .filter(ruleModel -> DefaultLogicFactory.LogicModel.isCenterRuleModel(ruleModel))
                .collect(Collectors.toList())
                .toArray(new String[0]);
    }
}
