package com.hengyuss.domain.activity.service.quota.rule.chain.impl;

import com.hengyuss.domain.activity.service.quota.rule.chain.IRaffleActivityChain;

public abstract class AbstractRaffleActivityChain implements IRaffleActivityChain {

    private IRaffleActivityChain next;

    @Override
    public IRaffleActivityChain next() {
        return next;
    }

    @Override
    public IRaffleActivityChain appendNext(IRaffleActivityChain chain) {
        this.next = chain;
        return next;
    }
}
