package com.hengyuss.domain.activity.service.quota.rule.chain.factory;

import com.hengyuss.domain.activity.service.quota.rule.chain.IRaffleActivityChain;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class RaffleActivityChainFactory {

    private final IRaffleActivityChain raffleActivityChain;

    public RaffleActivityChainFactory(Map<String, IRaffleActivityChain> chainMap) {
        IRaffleActivityChain nextChain = null;
        RaffleActivityChainType[] chainTypeValues = RaffleActivityChainType.values();

        for (int i = chainTypeValues.length - 1; i >= 0; i--) {
            IRaffleActivityChain chain = chainMap.get(chainTypeValues[i].getCode());
            if (chain == null) {
                throw new IllegalStateException("缺少责任链处理器: " + chainTypeValues[i].getCode());
            }
            chain.appendNext(nextChain);
            nextChain = chain;
        }
        this.raffleActivityChain = nextChain;

    }

    public IRaffleActivityChain openChain() {
        return this.raffleActivityChain;
    }


    public enum RaffleActivityChainType {
        DATE_VERIFY("raffle_activity_date_verify", "活动日期校验"),
        STATE_VERIFY("raffle_activity_state_verify", "活动状态校验"),
        STOCK_VERIFY("raffle_activity_stock_verify", "SKU库存校验"),
        STOCK_DEDUCTION("raffle_activity_stock_deduction", "SKU库存扣减");

        private final String code;
        private final String info;

        public String getCode() {
            return code;
        }

        public String getInfo() {
            return info;
        }

        private RaffleActivityChainType(String code, String info) {
            this.code = code;
            this.info = info;
        }

    }


}
