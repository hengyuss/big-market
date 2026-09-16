package com.hengyuss.domain.strategy.service.raffle;

import com.hengyuss.domain.strategy.model.entity.RaffleAwardEntity;
import com.hengyuss.domain.strategy.model.entity.RaffleFactorEntity;
import com.hengyuss.domain.strategy.model.entity.RuleActionEntity;
import com.hengyuss.domain.strategy.model.entity.StrategyEntity;
import com.hengyuss.domain.strategy.model.vo.RuleLogicCheckTypeVO;
import com.hengyuss.domain.strategy.model.vo.StrategyRuleModelVo;
import com.hengyuss.domain.strategy.repository.IStrategyRepository;
import com.hengyuss.domain.strategy.service.IRaffleStrategy;
import com.hengyuss.domain.strategy.service.armory.IStrategyDispatch;
import com.hengyuss.domain.strategy.service.rule.factory.DefaultLogicFactory;
import com.hengyuss.types.enums.ResponseCode;
import com.hengyuss.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

@Slf4j
public abstract class AbstractRaffleStrategy implements IRaffleStrategy {

    protected IStrategyRepository repository;

    protected IStrategyDispatch strategyDispatch;


    public AbstractRaffleStrategy(IStrategyRepository repository, IStrategyDispatch strategyDispatch) {
        this.repository = repository;
        this.strategyDispatch = strategyDispatch;
    }


    @Override
    public RaffleAwardEntity performRaffle(RaffleFactorEntity raffleFactorEntity) {
        String userId = raffleFactorEntity.getUserId();
        Long strategyId = raffleFactorEntity.getStrategyId();

        if (null == strategyId || StringUtils.isBlank(userId)) {
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), ResponseCode.ILLEGAL_PARAMETER.getInfo());
        }

        StrategyEntity strategyEntity = repository.queryStrategyEntityByStrategyId(strategyId);
        RuleActionEntity<RuleActionEntity.RaffleBeforeEntity> ruleActionEntity = this.doCheckRaffleBeforeLogic(RaffleFactorEntity.builder().userId(userId).strategyId(strategyId).build(), strategyEntity.ruleModels());
        if (RuleLogicCheckTypeVO.TAKE_OVER.getCode().equals(ruleActionEntity.getCode())) {
            if (DefaultLogicFactory.LogicModel.RULE_BLACKLIST.getCode().equals(ruleActionEntity.getRuleModel())) {
                return RaffleAwardEntity.builder()
                        .awardId(ruleActionEntity.getData().getAwardId())
                        .build();
            } else if (DefaultLogicFactory.LogicModel.RULE_WIGHT.getCode().equals(ruleActionEntity.getRuleModel())) {
                RuleActionEntity.RaffleBeforeEntity raffleBeforeEntity = ruleActionEntity.getData();
                String ruleWeightValueKey = raffleBeforeEntity.getRuleWeightValueKey();
                Integer awardId = strategyDispatch.getRandomAwardId(strategyId, ruleWeightValueKey);
                return RaffleAwardEntity.builder()
                        .awardId(awardId)
                        .build();
            }
        }
        Integer awardId = strategyDispatch.getRandomAwardId(strategyId);

        //抽奖中过滤
        StrategyRuleModelVo ruleModelVo = repository.queryStrategyStrategyRuleModelVo(strategyId, awardId);
        RuleActionEntity<RuleActionEntity.RaffleCenterEntity> centerRuleActionEntity = this.doCheckRaffleCenterLogic(RaffleFactorEntity.builder()
                .userId(userId)
                .strategyId(strategyId)
                .awardId(awardId)
                .build(), ruleModelVo.getRuleModels());
        if (RuleLogicCheckTypeVO.TAKE_OVER.getCode().equals(centerRuleActionEntity.getCode())) {
            log.info("抽奖中规则拦截, 通过抽奖后规则 rule_luck_award 走兜底策略");
            return RaffleAwardEntity.builder()
                    .awardDesc("抽奖中规则接管，需要执行兜底策略")
                    .build();
        }

        return RaffleAwardEntity.builder()
                .awardId(awardId)
                .build();
    }

    protected abstract RuleActionEntity<RuleActionEntity.RaffleBeforeEntity> doCheckRaffleBeforeLogic(RaffleFactorEntity raffleFactorEntity, String... logics);

    protected abstract RuleActionEntity<RuleActionEntity.RaffleCenterEntity> doCheckRaffleCenterLogic(RaffleFactorEntity raffleFactorEntity, String... logics);
}
