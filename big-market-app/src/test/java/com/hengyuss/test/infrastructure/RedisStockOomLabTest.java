package com.hengyuss.test.infrastructure;

import com.hengyuss.infrastructure.redis.IRedisService;
import com.hengyuss.infrastructure.redis.RedissonService;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Ignore;
import org.junit.Test;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.redisson.config.Config;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Redis noeviction 容量故障实验。
 *
 * <p>该测试只允许连接本地隔离环境，不应在生产环境执行。</p>
 */
public class RedisStockOomLabTest {

    private static final String STOCK_KEY = "lab:stock:oom";
    private static final String DIRTY_KEY = "lab:dirty:oom";
    private static final String DIRTY_MEMBER = "lab:sku:oom";

    private RedissonClient redissonClient;
    private IRedisService redisService;

    @Before
    public void setUp() {
        Config config = new Config();
        config.useSingleServer()
            .setAddress("redis://127.0.0.1:16379");

        redissonClient = Redisson.create(config);

        RedissonService redissonService = new RedissonService();
        ReflectionTestUtils.setField(
            redissonService,
            "redissonClient",
            redissonClient);

        redisService = redissonService;
    }

    @After
    public void tearDown() {
        if (redissonClient != null) {
            redissonClient.shutdown();
        }
    }

    @Test
    @Ignore("仅在手工注入 Redis OOM 后执行")
    public void reproduceStockDeductionUnderRedisOom() {
        long stockBefore = redisService.getAtomicLong(STOCK_KEY);
        boolean dirtyBefore = isDirtyMember();

        Throwable failure = null;

        try {
            long surplus = redisService.decrementAndMarkDirty(
                STOCK_KEY,
                DIRTY_KEY,
                DIRTY_MEMBER);

            System.out.println("surplus=" + surplus);
        } catch (Throwable throwable) {
            failure = throwable;
            System.out.println(
                "exception=" + throwable.getClass().getName());
            System.out.println(
                "message=" + throwable.getMessage());
        }

        long stockAfter = redisService.getAtomicLong(STOCK_KEY);
        boolean dirtyAfter = isDirtyMember();

        System.out.println("stockBefore=" + stockBefore);
        System.out.println("stockAfter=" + stockAfter);
        System.out.println("dirtyBefore=" + dirtyBefore);
        System.out.println("dirtyAfter=" + dirtyAfter);

        // 当前实验必须先成功复现 OOM。
        Assert.assertNotNull("没有复现 Redis OOM", failure);

        // 不允许出现库存扣减成功，但 dirty marker 丢失的半完成状态。
        boolean completelyFailed =
            stockAfter == stockBefore && !dirtyAfter;

        boolean completelySucceeded =
            stockAfter == stockBefore - 1 && dirtyAfter;

        Assert.assertTrue(
            "出现半完成：库存与 dirty marker 不一致",
            completelyFailed || completelySucceeded);
    }

    @Test
    public void stockDeductionSucceedsAfterCapacityRecovered() {
        long stockBefore = redisService.getAtomicLong(STOCK_KEY);
        boolean dirtyBefore = isDirtyMember();

        long surplus = redisService.decrementAndMarkDirty(
            STOCK_KEY,
            DIRTY_KEY,
            DIRTY_MEMBER);

        long stockAfter = redisService.getAtomicLong(STOCK_KEY);
        boolean dirtyAfter = isDirtyMember();

        System.out.println("surplus=" + surplus);
        System.out.println("stockBefore=" + stockBefore);
        System.out.println("stockAfter=" + stockAfter);
        System.out.println("dirtyBefore=" + dirtyBefore);
        System.out.println("dirtyAfter=" + dirtyAfter);

        Assert.assertEquals(10L, stockBefore);
        Assert.assertFalse(dirtyBefore);
        Assert.assertEquals(9L, surplus);
        Assert.assertEquals(9L, stockAfter);
        Assert.assertTrue(dirtyAfter);
    }

    /**
     * 库存两阶段协议的 Lua 使用 StringCodec 写入 dirty set，验证时必须遵守
     * 同一编码契约，不能使用 Redisson 默认的 Kryo 编码查询。
     */
    private boolean isDirtyMember() {
        return redissonClient
            .<String>getSet(DIRTY_KEY, StringCodec.INSTANCE)
            .contains(DIRTY_MEMBER);
    }
}
