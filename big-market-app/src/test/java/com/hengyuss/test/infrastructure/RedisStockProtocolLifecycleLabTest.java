package com.hengyuss.test.infrastructure;

import com.hengyuss.infrastructure.redis.IRedisService;
import com.hengyuss.infrastructure.redis.RedissonService;
import org.junit.After;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.redisson.Redisson;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.redisson.config.Config;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 库存两阶段任务协议的状态迁移实验。
 *
 * <p>依赖 RedisStockBacklogLabTest 产生的 lab ready 数据；只有显式传入
 * -Dredis.protocol.lab.enabled=true 才执行。</p>
 */
public class RedisStockProtocolLifecycleLabTest {

    private static final String READY_KEY =
        "lab:dirty:backlog:unique";
    private static final String OWNER_KEY =
        "lab:processing:backlog:owner";
    private static final String DEADLINE_KEY =
        "lab:processing:backlog:deadline";
    private static final String RETRY_KEY =
        "lab:processing:backlog:retry";
    private static final String DEAD_KEY =
        "lab:dead:backlog:set";
    private static final String DEAD_REASON_KEY =
        "lab:dead:backlog:reason";
    private static final String DEAD_TIME_KEY =
        "lab:dead:backlog:time";

    private static final String OWNER_TOKEN =
        "lab-instance-a";

    private RedissonClient redissonClient;
    private IRedisService redisService;

    @Before
    public void setUp() {
        Assume.assumeTrue(
            "仅在显式开启 Redis 两阶段协议实验时执行",
            Boolean.getBoolean("redis.protocol.lab.enabled"));

        Config config = new Config();
        config.useSingleServer()
            .setAddress("redis://127.0.0.1:16379")
            .setConnectionMinimumIdleSize(1)
            .setConnectionPoolSize(4);

        redissonClient = Redisson.create(config);

        RedissonService redissonService = new RedissonService();
        ReflectionTestUtils.setField(
            redissonService,
            "redissonClient",
            redissonClient);
        redisService = redissonService;

        restoreLabTasksToReady();
    }

    @After
    public void tearDown() {
        if (redissonClient != null) {
            redissonClient.shutdown();
        }
    }

    @Test
    public void claimMovesReadyTasksIntoLeasedProcessingState() {
        int claimCount = Integer.getInteger(
            "redis.protocol.lab.claim-count",
            200);

        List<Long> before = queryStats();
        long protocolMemoryBefore = protocolMemoryUsage();
        Assert.assertTrue(before.get(0) >= claimCount);
        Assert.assertEquals(0L, before.get(1).longValue());
        Assert.assertEquals(0L, before.get(2).longValue());

        long leaseUntil = System.currentTimeMillis() +
            TimeUnit.MINUTES.toMillis(10);
        long startedAt = System.nanoTime();

        List<String> claimed = redisService.claimDirtyKeys(
            READY_KEY,
            OWNER_KEY,
            DEADLINE_KEY,
            DEAD_KEY,
            claimCount,
            OWNER_TOKEN,
            leaseUntil);

        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(
            System.nanoTime() - startedAt);
        List<Long> after = queryStats();
        long protocolMemoryAfter = protocolMemoryUsage();

        System.out.println("claimCount=" + claimCount);
        System.out.println("claimedCount=" + claimed.size());
        System.out.println("claimElapsedMillis=" + elapsedMillis);
        System.out.println("statsBefore=" + before);
        System.out.println("statsAfter=" + after);
        System.out.println(
            "protocolMemoryBefore=" + protocolMemoryBefore);
        System.out.println(
            "protocolMemoryAfter=" + protocolMemoryAfter);
        System.out.println(
            "processingMemoryDelta=" +
                (protocolMemoryAfter - protocolMemoryBefore));
        System.out.println("sampleClaimedMember=" + claimed.get(0));

        Assert.assertEquals(claimCount, claimed.size());
        Assert.assertEquals(
            before.get(0) - claimCount,
            after.get(0).longValue());
        Assert.assertEquals(claimCount, after.get(1).longValue());
        Assert.assertEquals(claimCount, after.get(2).longValue());
        Assert.assertEquals(0L, after.get(3).longValue());
        Assert.assertEquals(0L, after.get(4).longValue());
    }

    private List<Long> queryStats() {
        return redisService.queryDirtyTaskStats(
            READY_KEY,
            OWNER_KEY,
            DEADLINE_KEY,
            RETRY_KEY,
            DEAD_KEY);
    }

    private long protocolMemoryUsage() {
        return memoryUsage(READY_KEY) +
            memoryUsage(OWNER_KEY) +
            memoryUsage(DEADLINE_KEY) +
            memoryUsage(RETRY_KEY) +
            memoryUsage(DEAD_KEY) +
            memoryUsage(DEAD_REASON_KEY) +
            memoryUsage(DEAD_TIME_KEY);
    }

    private long memoryUsage(String key) {
        String script =
            "local value = redis.call('memory', 'usage', KEYS[1]); " +
                "if not value then return 0 end; " +
                "return value;";

        Long bytes = redissonClient
            .getScript(StringCodec.INSTANCE)
            .eval(
                RScript.Mode.READ_ONLY,
                script,
                RScript.ReturnType.INTEGER,
                Collections.singletonList(key));
        return bytes == null ? 0L : bytes;
    }

    /**
     * 只重置 lab 协议状态，使认领实验可重复；不会接触项目业务键。
     */
    private void restoreLabTasksToReady() {
        String script =
            "local processing = redis.call('hkeys', KEYS[2]); " +
                "for _, member in ipairs(processing) do " +
                "  redis.call('sadd', KEYS[1], member); " +
                "end; " +
                "local dead = redis.call('smembers', KEYS[5]); " +
                "for _, member in ipairs(dead) do " +
                "  redis.call('sadd', KEYS[1], member); " +
                "end; " +
                "redis.call('del', KEYS[2], KEYS[3], KEYS[4], " +
                "  KEYS[5], KEYS[6], KEYS[7]); " +
                "return redis.call('scard', KEYS[1]);";

        redissonClient
            .getScript(StringCodec.INSTANCE)
            .eval(
                RScript.Mode.READ_WRITE,
                script,
                RScript.ReturnType.INTEGER,
                Arrays.asList(
                    READY_KEY,
                    OWNER_KEY,
                    DEADLINE_KEY,
                    RETRY_KEY,
                    DEAD_KEY,
                    DEAD_REASON_KEY,
                    DEAD_TIME_KEY));
    }
}
