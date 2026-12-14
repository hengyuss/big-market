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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 库存任务认领实例崩溃后的租约恢复实验。
 */
public class RedisStockLeaseRecoveryLabTest {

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
    private static final int CLAIM_COUNT = 200;
    private static final int RECOVER_BATCH_SIZE = 50;

    private RedissonClient redissonClient;
    private IRedisService redisService;

    @Before
    public void setUp() {
        Assume.assumeTrue(
            "仅在显式开启 Redis 租约恢复实验时执行",
            Boolean.getBoolean("redis.lease-recovery.lab.enabled"));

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
        prepareClaimedTasks();
    }

    @After
    public void tearDown() {
        if (redissonClient != null) {
            redissonClient.shutdown();
        }
    }

    @Test
    public void expiredLeasesAreRecoveredInBoundedBatches() {
        List<String> ownedMembers = loadOwnedMembers();
        Assert.assertEquals(CLAIM_COUNT, ownedMembers.size());

        long now = System.currentTimeMillis();
        long expiredAt = now - TimeUnit.SECONDS.toMillis(1);
        long expiredCount = redisService.rescheduleDirtyKeys(
            OWNER_KEY,
            DEADLINE_KEY,
            OWNER_TOKEN,
            ownedMembers,
            expiredAt);
        Assert.assertEquals(CLAIM_COUNT, expiredCount);

        List<Long> beforeRecovery = queryStats();
        long memoryBeforeRecovery = protocolMemoryUsage();
        List<Long> recoveredByRound = new ArrayList<>();

        for (int round = 1; round <= 10; round++) {
            List<Long> beforeRound = queryStats();
            long startedAt = System.nanoTime();
            long recovered = redisService.recoverExpiredDirtyKeys(
                READY_KEY,
                OWNER_KEY,
                DEADLINE_KEY,
                now,
                RECOVER_BATCH_SIZE);
            long elapsedMicros = TimeUnit.NANOSECONDS.toMicros(
                System.nanoTime() - startedAt);
            List<Long> afterRound = queryStats();

            recoveredByRound.add(recovered);
            System.out.println(
                "round=" + round +
                    " recovered=" + recovered +
                    " elapsedMicros=" + elapsedMicros +
                    " before=" + beforeRound +
                    " after=" + afterRound);

            Assert.assertTrue(recovered <= RECOVER_BATCH_SIZE);
            Assert.assertEquals(
                beforeRound.get(0) + recovered,
                afterRound.get(0).longValue());
            Assert.assertEquals(
                beforeRound.get(1) - recovered,
                afterRound.get(1).longValue());
            Assert.assertEquals(
                beforeRound.get(2) - recovered,
                afterRound.get(2).longValue());
            Assert.assertEquals(
                afterRound.get(1).longValue(),
                afterRound.get(2).longValue());

            if (recovered == 0) {
                break;
            }
        }

        List<Long> afterRecovery = queryStats();
        long memoryAfterRecovery = protocolMemoryUsage();

        System.out.println("beforeRecovery=" + beforeRecovery);
        System.out.println("afterRecovery=" + afterRecovery);
        System.out.println("recoveredByRound=" + recoveredByRound);
        System.out.println(
            "memoryBeforeRecovery=" + memoryBeforeRecovery);
        System.out.println(
            "memoryAfterRecovery=" + memoryAfterRecovery);

        Assert.assertEquals(
            Arrays.asList(50L, 50L, 50L, 50L, 0L),
            recoveredByRound);
        Assert.assertEquals(2000L, afterRecovery.get(0).longValue());
        Assert.assertEquals(0L, afterRecovery.get(1).longValue());
        Assert.assertEquals(0L, afterRecovery.get(2).longValue());
    }

    private void prepareClaimedTasks() {
        List<Long> stats = queryStats();
        Assert.assertTrue(
            "请先运行 RedisStockBacklogLabTest 产生 lab ready 数据",
            stats.get(0) >= CLAIM_COUNT);

        List<String> claimed = redisService.claimDirtyKeys(
            READY_KEY,
            OWNER_KEY,
            DEADLINE_KEY,
            DEAD_KEY,
            CLAIM_COUNT,
            OWNER_TOKEN,
            System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(10));
        Assert.assertEquals(CLAIM_COUNT, claimed.size());
    }

    private List<String> loadOwnedMembers() {
        List<Object> result = redissonClient
            .getScript(StringCodec.INSTANCE)
            .eval(
                RScript.Mode.READ_ONLY,
                "return redis.call('hkeys', KEYS[1]);",
                RScript.ReturnType.MULTI,
                Collections.singletonList(OWNER_KEY));

        List<String> members = new ArrayList<>(result.size());
        for (Object item : result) {
            members.add(String.valueOf(item));
        }
        return members;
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
