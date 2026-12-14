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
 * 单个持续失败 SKU 的重试、退避与死信状态实验。
 */
public class RedisStockPoisonTaskLabTest {

    private static final String READY_KEY =
        "lab:poison:stock:ready";
    private static final String OWNER_KEY =
        "lab:poison:stock:owner";
    private static final String DEADLINE_KEY =
        "lab:poison:stock:deadline";
    private static final String RETRY_KEY =
        "lab:poison:stock:retry";
    private static final String DEAD_KEY =
        "lab:poison:stock:dead";
    private static final String DEAD_REASON_KEY =
        "lab:poison:stock:dead:reason";
    private static final String DEAD_TIME_KEY =
        "lab:poison:stock:dead:time";

    private static final String POISON_MEMBER =
        "lab:activity-100301_sku-9011";
    private static final int MAX_RETRY_COUNT = 5;

    private RedissonClient redissonClient;
    private IRedisService redisService;

    @Before
    public void setUp() {
        Assume.assumeTrue(
            "仅在显式开启 Redis 毒丸任务实验时执行",
            Boolean.getBoolean("redis.poison-task.lab.enabled"));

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

        cleanLabKeys();
        redissonClient
            .<String>getSet(READY_KEY, StringCodec.INSTANCE)
            .add(POISON_MEMBER);
    }

    @After
    public void tearDown() {
        if (redissonClient != null) {
            redissonClient.shutdown();
        }
    }

    @Test
    public void persistentSingleSkuFailureEventuallyMovesToDead() {
        long memoryAtReady = protocolMemoryUsage();

        for (int attempt = 1; attempt <= MAX_RETRY_COUNT; attempt++) {
            String token = "lab-worker-attempt-" + attempt;
            List<String> claimed = redisService.claimDirtyKeys(
                READY_KEY,
                OWNER_KEY,
                DEADLINE_KEY,
                DEAD_KEY,
                1,
                token,
                System.currentTimeMillis() +
                    TimeUnit.SECONDS.toMillis(30));

            Assert.assertEquals(
                Collections.singletonList(POISON_MEMBER),
                claimed);

            long retryCount = redisService.incrementRetryCountIfOwned(
                OWNER_KEY,
                RETRY_KEY,
                token,
                POISON_MEMBER);
            Assert.assertEquals(attempt, retryCount);

            if (attempt < MAX_RETRY_COUNT) {
                long businessBackoffSeconds = 10L << (attempt - 1);

                // 真实任务会等待退避时间；实验将重试时间推进到过去，立即进入下一轮。
                long rescheduled = redisService.rescheduleDirtyKeys(
                    OWNER_KEY,
                    DEADLINE_KEY,
                    token,
                    Collections.singletonList(POISON_MEMBER),
                    System.currentTimeMillis() - 1);
                Assert.assertEquals(1L, rescheduled);

                List<Long> waitingRetryStats = queryStats();
                long recovered = redisService.recoverExpiredDirtyKeys(
                    READY_KEY,
                    OWNER_KEY,
                    DEADLINE_KEY,
                    System.currentTimeMillis(),
                    1);
                Assert.assertEquals(1L, recovered);

                System.out.println(
                    "attempt=" + attempt +
                        " retryCount=" + retryCount +
                        " businessBackoffSeconds=" +
                        businessBackoffSeconds +
                        " waitingRetryStats=" + waitingRetryStats +
                        " afterBackoffStats=" + queryStats());
                continue;
            }

            String reason =
                "MySQL 1205: Lock wait timeout exceeded; lab poison SKU";
            long deadLettered = redisService.deadLetterDirtyKeyIfOwned(
                READY_KEY,
                OWNER_KEY,
                DEADLINE_KEY,
                DEAD_KEY,
                DEAD_REASON_KEY,
                DEAD_TIME_KEY,
                token,
                POISON_MEMBER,
                reason,
                System.currentTimeMillis());
            Assert.assertEquals(1L, deadLettered);

            System.out.println(
                "attempt=" + attempt +
                    " retryCount=" + retryCount +
                    " movedToDead=" + deadLettered +
                    " finalStats=" + queryStats());
        }

        List<Long> finalStats = queryStats();
        long memoryAtDead = protocolMemoryUsage();

        String storedReason = redissonClient
            .<String, String>getMap(
                DEAD_REASON_KEY,
                StringCodec.INSTANCE)
            .get(POISON_MEMBER);
        Double deadTime = redissonClient
            .<String>getScoredSortedSet(
                DEAD_TIME_KEY,
                StringCodec.INSTANCE)
            .getScore(POISON_MEMBER);

        System.out.println("memoryAtReady=" + memoryAtReady);
        System.out.println("memoryAtDead=" + memoryAtDead);
        System.out.println("deadReason=" + storedReason);
        System.out.println("deadTime=" + deadTime);

        Assert.assertEquals(
            Arrays.asList(0L, 0L, 0L, 1L, 1L),
            finalStats);
        Assert.assertTrue(storedReason.contains("1205"));
        Assert.assertNotNull(deadTime);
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

    private void cleanLabKeys() {
        redissonClient.getKeys().delete(
            READY_KEY,
            OWNER_KEY,
            DEADLINE_KEY,
            RETRY_KEY,
            DEAD_KEY,
            DEAD_REASON_KEY,
            DEAD_TIME_KEY);
    }
}
