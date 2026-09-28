package com.hengyuss.domain.activity.service.rule.chain;

public interface IRaffleActivityChainArmory {

    IRaffleActivityChain next();

    IRaffleActivityChain appendNext(IRaffleActivityChain chain);
}
