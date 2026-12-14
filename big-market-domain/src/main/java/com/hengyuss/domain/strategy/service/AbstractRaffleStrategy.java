package com.hengyuss.domain.strategy.service;

import com.hengyuss.domain.strategy.model.entity.RaffleAwardEntity;
import com.hengyuss.domain.strategy.model.entity.RaffleFactorEntity;
import com.hengyuss.domain.strategy.model.entity.RuleActionEntity;
import com.hengyuss.domain.strategy.model.entity.StrategyAwardEntity;
import com.hengyuss.domain.strategy.repository.IStrategyRepository;
import com.hengyuss.domain.strategy.service.armory.IStrategyDispatch;
import com.hengyuss.domain.strategy.service.rule.chain.factory.DefaultLogicChainFactory;
import com.hengyuss.domain.strategy.service.rule.tree.factory.DefaultTreeFactory;
import com.hengyuss.types.enums.ResponseCode;
import com.hengyuss.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

@Slf4j
public abstract class AbstractRaffleStrategy implements IRaffleStrategy {

    protected IStrategyRepository repository;

    protected IStrategyDispatch strategyDispatch;

    protected DefaultLogicChainFactory logicChainFactory;

    protected DefaultTreeFactory treeFactory;


    public AbstractRaffleStrategy(IStrategyRepository repository, IStrategyDispatch strategyDispatch, DefaultLogicChainFactory logicChainFactory, DefaultTreeFactory treeFactory) {
        this.treeFactory = treeFactory;
        this.repository = repository;
        this.strategyDispatch = strategyDispatch;
        this.logicChainFactory = logicChainFactory;
    }


    @Override
    public RaffleAwardEntity performRaffle(RaffleFactorEntity raffleFactorEntity) {
        String userId = raffleFactorEntity.getUserId();
        Long strategyId = raffleFactorEntity.getStrategyId();

        if (null == strategyId || StringUtils.isBlank(userId)) {
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), ResponseCode.ILLEGAL_PARAMETER.getInfo());
        }

        DefaultLogicChainFactory.StrategyAwardVO strategyAwardVO = raffleLogicChain(userId, strategyId);
        if (!DefaultLogicChainFactory.LogicModel.RULE_DEFAULT.getCode().equals(strategyAwardVO.getLogicModel())) {
            StrategyAwardEntity awardEntity = repository.queryStrategyAwardEntity(strategyId, strategyAwardVO.getAwardId());
            return RaffleAwardEntity.builder()
                    .awardId(strategyAwardVO.getAwardId())
                    .awardConfig(strategyAwardVO.getAwardRuleValue())
                    .awardTitle(awardEntity.getAwardTitle())
                    .sort(awardEntity.getSort())
                    .build();
        }

        DefaultTreeFactory.StrategyAwardVO treeStrategyAwardVO = raffleRuleTree(userId, strategyId, strategyAwardVO.getAwardId());

        StrategyAwardEntity awardEntity = repository.queryStrategyAwardEntity(strategyId, treeStrategyAwardVO.getAwardId());
        return RaffleAwardEntity.builder()
                .awardId(treeStrategyAwardVO.getAwardId())
                .awardConfig(treeStrategyAwardVO.getRuleValue())
                .awardTitle(awardEntity.getAwardTitle())
                .sort(awardEntity.getSort())
                .build();
    }

    protected abstract DefaultLogicChainFactory.StrategyAwardVO raffleLogicChain(String userId, Long strategyId);

    protected abstract DefaultTreeFactory.StrategyAwardVO raffleRuleTree(String userId, Long strategyId, Integer awarId);

    protected abstract RuleActionEntity<RuleActionEntity.RaffleCenterEntity> doCheckRaffleCenterLogic(RaffleFactorEntity raffleFactorEntity, String... logics);
}
