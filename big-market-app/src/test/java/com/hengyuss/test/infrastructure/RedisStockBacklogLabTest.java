package com.hengyuss.test.infrastructure;

import com.hengyuss.infrastructure.redis.IRedisService;
import com.hengyuss.infrastructure.redis.RedissonService;
import org.junit.After;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.redisson.Redisson;
import org.redisson.api.RBatch;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.redisson.config.Config;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.concurrent.TimeUnit;

/**
 * 库存 dirty 任务积压实验。
 *
 * <p>显式传入 -Dredis.backlog.lab.enabled=true 才会执行。实验使用 lab:* 隔离键，
 * 对比相同数量的 Lua 调用在“单个热 SKU”和“大量不同 SKU”下的业务状态基数。</p>
 */
public class RedisStockBacklogLabTest {

    private static final String HOT_STOCK_KEY =
        "lab:stock:backlog:hot";
    private static final String HOT_DIRTY_KEY =
        "lab:dirty:backlog:hot";
    private static final String HOT_MEMBER =
        "lab:sku:backlog:hot";

    private static final String UNIQUE_STOCK_PREFIX =
        "lab:stock:backlog:unique:";
    private static final String UNIQUE_DIRTY_KEY =
        "lab:dirty:backlog:unique";
    private static final String UNIQUE_MEMBER_PREFIX =
        "lab:sku:backlog:unique:";

    private RedissonClient redissonClient;
    private IRedisService redisService;

    @Before
    public void setUp() {
        Assume.assumeTrue(
            "仅在显式开启 Redis 积压实验时执行",
            Boolean.getBoolean("redis.backlog.lab.enabled"));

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
    }

    @After
    public void tearDown() {
        if (redissonClient != null) {
            redissonClient.shutdown();
        }
    }

    @Test
    public void compareHotSkuWithHighCardinalityBacklog() {
        int operationCount = Integer.getInteger(
            "redis.backlog.lab.count",
            2000);
        Assert.assertTrue(operationCount > 0);

        prepareHotSku(operationCount);
        prepareUniqueSkus(operationCount);

        long hotStartedAt = System.nanoTime();
        for (int i = 0; i < operationCount; i++) {
            redisService.decrementAndMarkDirty(
                HOT_STOCK_KEY,
                HOT_DIRTY_KEY,
                HOT_MEMBER);
        }
        long hotElapsedMillis = elapsedMillis(hotStartedAt);

        long uniqueStartedAt = System.nanoTime();
        for (int i = 0; i < operationCount; i++) {
            redisService.decrementAndMarkDirty(
                UNIQUE_STOCK_PREFIX + i,
                UNIQUE_DIRTY_KEY,
                UNIQUE_MEMBER_PREFIX + i);
        }
        long uniqueElapsedMillis = elapsedMillis(uniqueStartedAt);

        int hotDirtyCount = dirtyCount(HOT_DIRTY_KEY);
        int uniqueDirtyCount = dirtyCount(UNIQUE_DIRTY_KEY);
        long hotDirtyMemoryBytes = memoryUsage(HOT_DIRTY_KEY);
        long uniqueDirtyMemoryBytes = memoryUsage(UNIQUE_DIRTY_KEY);

        System.out.println("operationCount=" + operationCount);
        System.out.println("hotElapsedMillis=" + hotElapsedMillis);
        System.out.println("hotDirtyCount=" + hotDirtyCount);
        System.out.println("hotDirtyMemoryBytes=" + hotDirtyMemoryBytes);
        System.out.println("uniqueElapsedMillis=" + uniqueElapsedMillis);
        System.out.println("uniqueDirtyCount=" + uniqueDirtyCount);
        System.out.println(
            "uniqueDirtyMemoryBytes=" + uniqueDirtyMemoryBytes);
        System.out.println(
            "uniqueBytesPerDirtyMember=" +
                (uniqueDirtyMemoryBytes / (double) uniqueDirtyCount));

        Assert.assertEquals(1, hotDirtyCount);
        Assert.assertEquals(operationCount, uniqueDirtyCount);
        Assert.assertEquals(
            1L,
            redisService.getAtomicLong(HOT_STOCK_KEY).longValue());
        Assert.assertEquals(
            1L,
            redisService.getAtomicLong(
                UNIQUE_STOCK_PREFIX + (operationCount - 1)).longValue());
    }

    private void prepareHotSku(int operationCount) {
        redisService.setAtomicLong(HOT_STOCK_KEY, operationCount + 1);
    }

    private void prepareUniqueSkus(int operationCount) {
        RBatch batch = redissonClient.createBatch();
        for (int i = 0; i < operationCount; i++) {
            batch.getAtomicLong(UNIQUE_STOCK_PREFIX + i).setAsync(2L);
        }
        batch.execute();
    }

    private int dirtyCount(String key) {
        return redissonClient
            .<String>getSet(key, StringCodec.INSTANCE)
            .size();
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

    private long elapsedMillis(long startedAtNanos) {
        return TimeUnit.NANOSECONDS.toMillis(
            System.nanoTime() - startedAtNanos);
    }

    private void cleanLabKeys() {
        redissonClient.getKeys().delete(
            HOT_STOCK_KEY,
            HOT_DIRTY_KEY,
            UNIQUE_DIRTY_KEY);
        redissonClient.getKeys().deleteByPattern(
            UNIQUE_STOCK_PREFIX + "*");
    }
}
