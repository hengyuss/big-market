-- 隔离抽奖压测数据（MySQL 8.0）
--
-- 目标：构造一条只命中奖品 101（user_credit_random）的完整业务链路，
-- 避免现有活动 100301 中尚未实现的 openai_* 发奖器干扰压测结果。
--
-- 固定标识：
--   activity_id / strategy_id = 980001
--   activity_count_id / sku   = 98001
--   users                     = perf980-000000 .. perf980-000999
--
-- 注意：本脚本不是“重置脚本”。重复执行会因唯一键冲突而失败，防止静默覆盖实验数据。

SET NAMES utf8mb4;
SET SESSION cte_max_recursion_depth = 2000;
USE big_market;

SET @perf_activity_id = 980001;
SET @perf_strategy_id = 980001;
SET @perf_activity_count_id = 98001;
SET @perf_sku = 98001;
SET @perf_user_count = 1000;
SET @perf_user_quota = 1000;
SET @perf_award_stock = 200000;

DROP TEMPORARY TABLE IF EXISTS perf_raffle_users;
CREATE TEMPORARY TABLE perf_raffle_users (
    user_id VARCHAR(32) NOT NULL PRIMARY KEY,
    db_idx TINYINT UNSIGNED NOT NULL,
    tb_idx TINYINT UNSIGNED NOT NULL
);

-- 完整复刻 DBRouterStrategyHashCode：
--   hash = Java String.hashCode()
--   idx  = (hash ^ (hash >>> 16)) & (dbCount * tbCount - 1)
-- 当前配置 dbCount=2、tbCount=4，所以总槽位为 8。
INSERT INTO perf_raffle_users (user_id, db_idx, tb_idx)
WITH RECURSIVE
user_numbers AS (
    SELECT 0 AS n
    UNION ALL
    SELECT n + 1
    FROM user_numbers
    WHERE n + 1 < @perf_user_count
),
users AS (
    SELECT CONCAT('perf980-', LPAD(n, 6, '0')) AS user_id
    FROM user_numbers
),
hash_steps AS (
    SELECT user_id, 1 AS char_pos, CAST(0 AS UNSIGNED) AS hash_value
    FROM users

    UNION ALL

    SELECT
        user_id,
        char_pos + 1,
        MOD(
            hash_value * 31 + ASCII(SUBSTRING(user_id, char_pos, 1)),
            4294967296
        ) AS hash_value
    FROM hash_steps
    WHERE char_pos <= CHAR_LENGTH(user_id)
),
routed AS (
    SELECT
        user_id,
        ((hash_value ^ (hash_value >> 16)) & 7) AS slot_idx
    FROM hash_steps
    WHERE char_pos = CHAR_LENGTH(user_id) + 1
)
SELECT
    user_id,
    FLOOR(slot_idx / 4) + 1 AS db_idx,
    MOD(slot_idx, 4) AS tb_idx
FROM routed;

START TRANSACTION;

INSERT INTO big_market.raffle_activity (
    activity_id,
    activity_name,
    activity_desc,
    begin_date_time,
    end_date_time,
    strategy_id,
    state
) VALUES (
    @perf_activity_id,
    '隔离抽奖压测活动',
    '只命中奖品101，用于2C4G环境下的稳定态吞吐与一致性实验',
    '2025-01-01 00:00:00',
    '2035-12-31 23:59:59',
    @perf_strategy_id,
    'open'
);

INSERT INTO big_market.raffle_activity_count (
    activity_count_id,
    total_count,
    day_count,
    month_count
) VALUES (
    @perf_activity_count_id,
    @perf_user_quota,
    @perf_user_quota,
    @perf_user_quota
);

INSERT INTO big_market.raffle_activity_sku (
    sku,
    activity_id,
    activity_count_id,
    stock_count,
    stock_count_surplus,
    product_amount
) VALUES (
    @perf_sku,
    @perf_activity_id,
    @perf_activity_count_id,
    @perf_award_stock,
    @perf_award_stock,
    0.00
);

INSERT INTO big_market.strategy (
    strategy_id,
    strategy_desc,
    rule_models
) VALUES (
    @perf_strategy_id,
    '隔离压测策略：100%随机积分',
    NULL
);

INSERT INTO big_market.strategy_award (
    strategy_id,
    award_id,
    award_title,
    award_subtitle,
    award_count,
    award_count_surplus,
    award_rate,
    rule_models,
    sort
) VALUES (
    @perf_strategy_id,
    101,
    '随机积分',
    '压测专用，唯一奖品',
    @perf_award_stock,
    @perf_award_stock,
    1.0000,
    'tree_luck_award',
    1
);

-- 活动账户、日账户、月账户提前建好，第一轮测稳定态，不混入首次开户竞争。
INSERT INTO big_market_01.raffle_activity_account (
    user_id,
    activity_id,
    total_count,
    total_count_surplus,
    day_count,
    day_count_surplus,
    month_count,
    month_count_surplus
)
SELECT
    user_id,
    @perf_activity_id,
    @perf_user_quota,
    @perf_user_quota,
    @perf_user_quota,
    @perf_user_quota,
    @perf_user_quota,
    @perf_user_quota
FROM perf_raffle_users
WHERE db_idx = 1;

INSERT INTO big_market_02.raffle_activity_account (
    user_id,
    activity_id,
    total_count,
    total_count_surplus,
    day_count,
    day_count_surplus,
    month_count,
    month_count_surplus
)
SELECT
    user_id,
    @perf_activity_id,
    @perf_user_quota,
    @perf_user_quota,
    @perf_user_quota,
    @perf_user_quota,
    @perf_user_quota,
    @perf_user_quota
FROM perf_raffle_users
WHERE db_idx = 2;

INSERT INTO big_market_01.raffle_activity_account_day (
    user_id,
    activity_id,
    day,
    day_count,
    day_count_surplus
)
SELECT
    user_id,
    @perf_activity_id,
    DATE_FORMAT(CURDATE(), '%Y-%m-%d'),
    @perf_user_quota,
    @perf_user_quota
FROM perf_raffle_users
WHERE db_idx = 1;

INSERT INTO big_market_02.raffle_activity_account_day (
    user_id,
    activity_id,
    day,
    day_count,
    day_count_surplus
)
SELECT
    user_id,
    @perf_activity_id,
    DATE_FORMAT(CURDATE(), '%Y-%m-%d'),
    @perf_user_quota,
    @perf_user_quota
FROM perf_raffle_users
WHERE db_idx = 2;

INSERT INTO big_market_01.raffle_activity_account_month (
    user_id,
    activity_id,
    month,
    month_count,
    month_count_surplus
)
SELECT
    user_id,
    @perf_activity_id,
    DATE_FORMAT(CURDATE(), '%Y-%m'),
    @perf_user_quota,
    @perf_user_quota
FROM perf_raffle_users
WHERE db_idx = 1;

INSERT INTO big_market_02.raffle_activity_account_month (
    user_id,
    activity_id,
    month,
    month_count,
    month_count_surplus
)
SELECT
    user_id,
    @perf_activity_id,
    DATE_FORMAT(CURDATE(), '%Y-%m'),
    @perf_user_quota,
    @perf_user_quota
FROM perf_raffle_users
WHERE db_idx = 2;

-- 随机积分发奖会更新积分账户。预建账户可避免“首次 insert 竞争”污染稳定态基线。
INSERT INTO big_market_01.user_credit_account (
    user_id,
    total_amount,
    available_amount,
    account_status
)
SELECT user_id, 0.00, 0.00, 'open'
FROM perf_raffle_users
WHERE db_idx = 1;

INSERT INTO big_market_02.user_credit_account (
    user_id,
    total_amount,
    available_amount,
    account_status
)
SELECT user_id, 0.00, 0.00, 'open'
FROM perf_raffle_users
WHERE db_idx = 2;

COMMIT;

SELECT db_idx, COUNT(*) AS user_count
FROM perf_raffle_users
GROUP BY db_idx
ORDER BY db_idx;

SELECT
    @perf_activity_id AS activity_id,
    @perf_strategy_id AS strategy_id,
    @perf_award_stock AS initial_stock,
    @perf_user_count AS user_count,
    @perf_user_quota AS quota_per_user;
