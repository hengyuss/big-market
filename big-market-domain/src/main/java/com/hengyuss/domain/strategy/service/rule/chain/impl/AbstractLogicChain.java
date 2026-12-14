package com.hengyuss.domain.strategy.service.rule.chain.impl;

import com.hengyuss.domain.strategy.service.rule.chain.ILogicChain;

public abstract class AbstractLogicChain implements ILogicChain {

    private ILogicChain next;

    @Override
    public ILogicChain next() {
        return next;
    }

    @Override
    public void appendLogic(ILogicChain next) {
        this.next = next;
    }

    protected abstract String getRuleModel();
}
