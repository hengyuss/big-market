package com.hengyuss.domain.activity.service.quota.rule.chain;

public interface IRaffleActivityChainArmory {

    IRaffleActivityChain next();

    IRaffleActivityChain appendNext(IRaffleActivityChain chain);
}
