package com.hengyuss.types.event;

import java.util.UUID;

/**
 * 事件消息ID生成器。
 */
public final class EventIdGenerator {

    private EventIdGenerator() {
    }

    public static String nextId() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
