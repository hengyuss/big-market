package com.hengyuss.infrastructure.redis;

import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.redisson.api.*;
import org.redisson.client.codec.StringCodec;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Redis 服务 - Redisson
 *
 * @author Fuzhengwei bugstack.cn @小傅哥
 */
@Service("redissonService")
public class RedissonService implements IRedisService {

    @Resource
    private RedissonClient redissonClient;

    public <T> void setValue(String key, T value) {
        redissonClient.<T>getBucket(key).set(value);
    }

    @Override
    public <T> void setValue(String key, T value, long expired) {
        RBucket<T> bucket = redissonClient.getBucket(key);
        bucket.set(value, Duration.ofMillis(expired));
    }

    public <T> T getValue(String key) {
        return redissonClient.<T>getBucket(key).get();
    }

    @Override
    public <T> RQueue<T> getQueue(String key) {
        return redissonClient.getQueue(key);
    }

    @Override
    public <T> RBlockingQueue<T> getBlockingQueue(String key) {
        return redissonClient.getBlockingQueue(key);
    }

    @Override
    public <T> RDelayedQueue<T> getDelayedQueue(RBlockingQueue<T> rBlockingQueue) {
        return redissonClient.getDelayedQueue(rBlockingQueue);
    }

    @Override
    public long incr(String key) {
        return redissonClient.getAtomicLong(key).incrementAndGet();
    }

    @Override
    public long incrBy(String key, long delta) {
        return redissonClient.getAtomicLong(key).addAndGet(delta);
    }

    @Override
    public long decr(String key) {
        return redissonClient.getAtomicLong(key).decrementAndGet();
    }

    @Override
    public long decrBy(String key, long delta) {
        return redissonClient.getAtomicLong(key).addAndGet(-delta);
    }

    @Override
    public long decrementAndMarkDirty(String stockKey, String dirtySetKey, String dirtyMember) {
        String luaScript =
                "local current = redis.call('get', KEYS[1]); " +
                "if not current or tonumber(current) <= 0 then return -1 end; " +
                "local surplus = redis.call('decr', KEYS[1]); " +
                "redis.call('sadd', KEYS[2], ARGV[1]); " +
                "return surplus;";

        Long surplus = redissonClient.getScript(StringCodec.INSTANCE).eval(
                RScript.Mode.READ_WRITE,
                luaScript,
                RScript.ReturnType.INTEGER,
                Arrays.asList(stockKey, dirtySetKey),
                dirtyMember);
        return null == surplus ? -1L : surplus;
    }

    @Override
    public void remove(String key) {
        redissonClient.getBucket(key).delete();
    }

    @Override
    public boolean isExists(String key) {
        return redissonClient.getBucket(key).isExists();
    }

    public void addToSet(String key, String value) {
        RSet<String> set = redissonClient.getSet(key);
        set.add(value);
    }

    public boolean isSetMember(String key, String value) {
        RSet<String> set = redissonClient.getSet(key);
        return set.contains(value);
    }

    public void addToList(String key, String value) {
        RList<String> list = redissonClient.getList(key);
        list.add(value);
    }

    public String getFromList(String key, int index) {
        RList<String> list = redissonClient.getList(key);
        return list.get(index);
    }

    @Override
    public <K, V> RMap<K, V> getMap(String key) {
        return redissonClient.getMap(key);
    }

    @Override
    public <T> RSet<T> getSet(String key) {
        return redissonClient.getSet(key);
    }

    public void addToMap(String key, String field, String value) {
        RMap<String, String> map = redissonClient.getMap(key);
        map.put(field, value);
    }

    public String getFromMap(String key, String field) {
        RMap<String, String> map = redissonClient.getMap(key);
        return map.get(field);
    }

    @Override
    public <K, V> V getFromMap(String key, K field) {
        return redissonClient.<K, V>getMap(key).get(field);
    }

    public void addToSortedSet(String key, String value) {
        RSortedSet<String> sortedSet = redissonClient.getSortedSet(key);
        sortedSet.add(value);
    }

    @Override
    public RLock getLock(String key) {
        return redissonClient.getLock(key);
    }

    @Override
    public RLock getFairLock(String key) {
        return redissonClient.getFairLock(key);
    }

    @Override
    public RReadWriteLock getReadWriteLock(String key) {
        return redissonClient.getReadWriteLock(key);
    }

    @Override
    public RSemaphore getSemaphore(String key) {
        return redissonClient.getSemaphore(key);
    }

    @Override
    public RPermitExpirableSemaphore getPermitExpirableSemaphore(String key) {
        return redissonClient.getPermitExpirableSemaphore(key);
    }

    @Override
    public RCountDownLatch getCountDownLatch(String key) {
        return redissonClient.getCountDownLatch(key);
    }

    @Override
    public <T> RBloomFilter<T> getBloomFilter(String key) {
        return redissonClient.getBloomFilter(key);
    }

    @Override
    public Long getAtomicLong(String key) {
        return redissonClient.getAtomicLong(key).get();
    }

    @Override
    public Long getAtomicLongIfExists(String key) {
        String luaScript =
            "local value = redis.call('get', KEYS[1]); " +
                "if not value then return nil end; " +
                "return tonumber(value);";

        return redissonClient
            .getScript(StringCodec.INSTANCE)
            .eval(
                RScript.Mode.READ_ONLY,
                luaScript,
                RScript.ReturnType.INTEGER,
                Collections.singletonList(key));
    }

    @Override
    public void setAtomicLong(String cacheKey, Long awardCount) {
        redissonClient.getAtomicLong(cacheKey).set(awardCount);
    }

    @Override
    public void setAtomicLong(String cacheKey, Integer awardCount) {
        redissonClient.getAtomicLong(cacheKey).set(Long.valueOf(awardCount));
    }

    @Override
    public Boolean setNX(String lockKey) {
        return redissonClient.getBucket(lockKey).trySet("lock");
    }

    @Override
    public Boolean setNX(String lockKey, long expireMills, TimeUnit timeUnit) {
        return redissonClient.getBucket(lockKey).trySet("lock", expireMills, timeUnit);
    }

    @Override
    public List<String> claimDirtyKeys(String readyKey, String processingOwnerKey,
                                       String processingDeadlineKey, String deadKey,
                                       int maxClaimCount,
                                       String token, long deadlineTimeMillis) {
        if (maxClaimCount <= 0) return Collections.emptyList();

        String luaScript =
                "local maxClaim = tonumber(ARGV[1]); " +
                "local token = ARGV[2]; " +
                "local deadline = tonumber(ARGV[3]); " +
                "local readyCount = redis.call('scard', KEYS[1]); " +
                "local maxScan = math.min(readyCount, maxClaim * 4); " +
                "local claimed = {}; " +
                "local deferred = {}; " +
                "for i = 1, maxScan do " +
                "  if #claimed >= maxClaim then break end; " +
                "  local member = redis.call('spop', KEYS[1]); " +
                "  if not member then break end; " +
                "  if redis.call('sismember', KEYS[4], member) == 0 then " +
                "    if redis.call('hexists', KEYS[2], member) == 0 then " +
                "      redis.call('hset', KEYS[2], member, token); " +
                "      redis.call('zadd', KEYS[3], deadline, member); " +
                "      table.insert(claimed, member); " +
                "    else " +
                "      table.insert(deferred, member); " +
                "    end; " +
                "  end; " +
                "end; " +
                "for _, member in ipairs(deferred) do " +
                "  redis.call('sadd', KEYS[1], member); " +
                "end; " +
                "return claimed;";

        List<Object> result = redissonClient.getScript(StringCodec.INSTANCE).eval(
                RScript.Mode.READ_WRITE,
                luaScript,
                RScript.ReturnType.MULTI,
                Arrays.asList(readyKey, processingOwnerKey, processingDeadlineKey, deadKey),
                String.valueOf(maxClaimCount), token, String.valueOf(deadlineTimeMillis));
        if (null == result || result.isEmpty()) return Collections.emptyList();

        List<String> claimedKeys = new ArrayList<>(result.size());
        for (Object item : result) {
            claimedKeys.add(String.valueOf(item));
        }
        return claimedKeys;
    }

    @Override
    public List<Long> queryDirtyTaskStats(
        String readyKey,
        String processingOwnerKey,
        String processingDeadlineKey,
        String retryCountKey,
        String deadKey) {

        String luaScript =
            "return {" +
                "redis.call('scard', KEYS[1]), " +
                "redis.call('hlen', KEYS[2]), " +
                "redis.call('zcard', KEYS[3]), " +
                "redis.call('hlen', KEYS[4]), " +
                "redis.call('scard', KEYS[5])" +
                "};";

        List<Object> result = redissonClient.getScript(StringCodec.INSTANCE).eval(
            RScript.Mode.READ_ONLY,
            luaScript,
            RScript.ReturnType.MULTI,
            Arrays.asList(
                readyKey,
                processingOwnerKey,
                processingDeadlineKey,
                retryCountKey,
                deadKey));

        if (null == result || result.size() != 5) {
            throw new IllegalStateException("库存同步 Redis 任务状态快照返回结果不完整");
        }

        List<Long> counts = new ArrayList<>(result.size());
        for (Object item : result) {
            counts.add(Long.valueOf(String.valueOf(item)));
        }
        return counts;
    }

    @Override
    public long ackDirtyKeys(String processingOwnerKey, String processingDeadlineKey,
                             String retryCountKey, String token, List<String> keys) {
        if (null == keys || keys.isEmpty()) return 0L;

        String luaScript =
                "local token = ARGV[1]; " +
                "local acked = 0; " +
                "for i = 2, #ARGV do " +
                "  local member = ARGV[i]; " +
                "  if redis.call('hget', KEYS[1], member) == token then " +
                "    redis.call('hdel', KEYS[1], member); " +
                "    redis.call('zrem', KEYS[2], member); " +
                "    redis.call('hdel', KEYS[3], member); " +
                "    acked = acked + 1; " +
                "  end; " +
                "end; " +
                "return acked;";

        Object[] args = new Object[keys.size() + 1];
        args[0] = token;
        for (int i = 0; i < keys.size(); i++) {
            args[i + 1] = keys.get(i);
        }
        Long acked = redissonClient.getScript(StringCodec.INSTANCE).eval(
                RScript.Mode.READ_WRITE,
                luaScript,
                RScript.ReturnType.INTEGER,
                Arrays.asList(processingOwnerKey, processingDeadlineKey, retryCountKey),
                args);
        return null == acked ? 0L : acked;
    }

    @Override
    public long recoverExpiredDirtyKeys(String readyKey, String processingOwnerKey,
                                        String processingDeadlineKey, long currentTimeMillis,
                                        int maxRecoverCount) {
        if (maxRecoverCount <= 0) return 0L;

        String luaScript =
                "local now = tonumber(ARGV[1]); " +
                "local maxRecover = tonumber(ARGV[2]); " +
                "local expired = redis.call('zrangebyscore', KEYS[3], '-inf', now, 'LIMIT', 0, maxRecover); " +
                "for _, member in ipairs(expired) do " +
                "  redis.call('hdel', KEYS[2], member); " +
                "  redis.call('zrem', KEYS[3], member); " +
                "  redis.call('sadd', KEYS[1], member); " +
                "end; " +
                "return #expired;";

        Long recovered = redissonClient.getScript(StringCodec.INSTANCE).eval(
                RScript.Mode.READ_WRITE,
                luaScript,
                RScript.ReturnType.INTEGER,
                Arrays.asList(readyKey, processingOwnerKey, processingDeadlineKey),
                String.valueOf(currentTimeMillis), String.valueOf(maxRecoverCount));
        return null == recovered ? 0L : recovered;
    }

    @Override
    public long rescheduleDirtyKeys(String processingOwnerKey, String processingDeadlineKey,
        String token, List<String> keys, long retryTimeMillis) {
        if (null == keys || keys.isEmpty()) {
            return 0L;
        }

        String luaScript =
            "local token = ARGV[1]; " +
                "local retryAt = tonumber(ARGV[2]); " +
                "local updated = 0; " +
                "for i = 3, #ARGV do " +
                "  local member = ARGV[i]; " +
                "  if redis.call('hget', KEYS[1], member) == token then " +
                "    redis.call('zadd', KEYS[2], retryAt, member); " +
                "    updated = updated + 1; " +
                "  end; " +
                "end; " +
                "return updated;";

        Object[] args = new Object[keys.size() + 2];
        args[0] = token;
        args[1] = String.valueOf(retryTimeMillis);

        for (int i = 0; i < keys.size(); i++) {
            args[i + 2] = keys.get(i);
        }

        Long updated = redissonClient
            .getScript(StringCodec.INSTANCE)
            .eval(
                RScript.Mode.READ_WRITE,
                luaScript,
                RScript.ReturnType.INTEGER,
                Arrays.asList(
                    processingOwnerKey,
                    processingDeadlineKey),
                args);

        return null == updated ? 0L : updated;
    }

    @Override
    public List<String> renewDirtyKeyLeases(String processingOwnerKey, String processingDeadlineKey,
        String token, List<String> keys, long newDeadlineMillis) {
        if (null == keys || keys.isEmpty()) {
            return Collections.emptyList();
        }

        String luaScript =
            "local token = ARGV[1]; " +
                "local deadline = tonumber(ARGV[2]); " +
                "local renewed = {}; " +
                "for i = 3, #ARGV do " +
                "  local member = ARGV[i]; " +
                "  if redis.call('hget', KEYS[1], member) == token then " +
                "    redis.call('zadd', KEYS[2], deadline, member); " +
                "    table.insert(renewed, member); " +
                "  end; " +
                "end; " +
                "return renewed;";

        Object[] args = new Object[keys.size() + 2];
        args[0] = token;
        args[1] = String.valueOf(newDeadlineMillis);

        for (int i = 0; i < keys.size(); i++) {
            args[i + 2] = keys.get(i);
        }

        List<Object> result = redissonClient
            .getScript(StringCodec.INSTANCE)
            .eval(
                RScript.Mode.READ_WRITE,
                luaScript,
                RScript.ReturnType.MULTI,
                Arrays.asList(
                    processingOwnerKey,
                    processingDeadlineKey),
                args);

        if (null == result || result.isEmpty()) {
            return Collections.emptyList();
        }

        List<String> renewedKeys = new ArrayList<>(result.size());
        for (Object item : result) {
            renewedKeys.add(String.valueOf(item));
        }

        return renewedKeys;
    }

    @Override
    public long incrementRetryCountIfOwned(String processingOwnerKey, String retryCountKey,
        String token, String dirtyKey) {
        String luaScript =
            "local owner = redis.call('hget', KEYS[1], ARGV[1]); " +
                "if owner ~= ARGV[2] then " +
                "  return -1; " +
                "end; " +
                "return redis.call('hincrby', KEYS[2], ARGV[1], 1);";

        Long retryCount = redissonClient
            .getScript(StringCodec.INSTANCE)
            .eval(
                RScript.Mode.READ_WRITE,
                luaScript,
                RScript.ReturnType.INTEGER,
                Arrays.asList(
                    processingOwnerKey,
                    retryCountKey),
                dirtyKey,
                token);

        return null == retryCount ? -1L : retryCount;
    }

    @Override
    public long deadLetterDirtyKeyIfOwned(
        String readyKey,
        String processingOwnerKey,
        String processingDeadlineKey,
        String deadKey,
        String deadReasonKey,
        String deadTimeKey,
        String token,
        String dirtyKey,
        String reason,
        long deadTimeMillis) {

        String luaScript =
            "local owner = redis.call('hget', KEYS[2], ARGV[1]); " +
                "if owner ~= ARGV[2] then " +
                "  return 0; " +
                "end; " +
                "redis.call('srem', KEYS[1], ARGV[1]); " +
                "redis.call('hdel', KEYS[2], ARGV[1]); " +
                "redis.call('zrem', KEYS[3], ARGV[1]); " +
                "redis.call('sadd', KEYS[4], ARGV[1]); " +
                "redis.call('hset', KEYS[5], ARGV[1], ARGV[3]); " +
                "redis.call('zadd', KEYS[6], ARGV[4], ARGV[1]); " +
                "return 1;";

        Long moved = redissonClient
            .getScript(StringCodec.INSTANCE)
            .eval(
                RScript.Mode.READ_WRITE,
                luaScript,
                RScript.ReturnType.INTEGER,
                Arrays.asList(
                    readyKey,
                    processingOwnerKey,
                    processingDeadlineKey,
                    deadKey,
                    deadReasonKey,
                    deadTimeKey),
                dirtyKey,
                token,
                reason,
                String.valueOf(deadTimeMillis));

        return null == moved ? 0L : moved;
    }

    @Override
    public long replayDeadDirtyKey(
        String readyKey,
        String processingOwnerKey,
        String processingDeadlineKey,
        String retryCountKey,
        String deadKey,
        String deadReasonKey,
        String deadTimeKey,
        String dirtyKey) {

        String luaScript =
            "local member = ARGV[1]; " +
                "if redis.call('sismember', KEYS[5], member) == 0 then " +
                "  return 0; " +
                "end; " +
                "if redis.call('hexists', KEYS[2], member) == 1 then " +
                "  return -1; " +
                "end; " +
                "redis.call('srem', KEYS[5], member); " +
                "redis.call('hdel', KEYS[6], member); " +
                "redis.call('zrem', KEYS[7], member); " +
                "redis.call('hdel', KEYS[4], member); " +
                "redis.call('zrem', KEYS[3], member); " +
                "redis.call('sadd', KEYS[1], member); " +
                "return 1;";

        Long result = redissonClient
            .getScript(StringCodec.INSTANCE)
            .eval(
                RScript.Mode.READ_WRITE,
                luaScript,
                RScript.ReturnType.INTEGER,
                Arrays.asList(
                    readyKey,
                    processingOwnerKey,
                    processingDeadlineKey,
                    retryCountKey,
                    deadKey,
                    deadReasonKey,
                    deadTimeKey),
                dirtyKey);

        return null == result ? 0L : result;
    }

}
