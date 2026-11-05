-- Big Market local mock data
-- Safe to execute repeatedly. Business IDs use the isolated 99xxxx range.
--
-- Route results for dbCount=2 and tbCount=4:
-- mock_user_001 -> big_market_01 / table suffix 001
-- mock_user_002 -> big_market_01 / table suffix 000
-- mock_user_003 -> big_market_02 / table suffix 003
-- mock_user_004 -> big_market_02 / table suffix 002

-- --------------------------------------------------------------------------
-- Configuration database
-- --------------------------------------------------------------------------
USE big_market;
START TRANSACTION;

INSERT INTO strategy (strategy_id, strategy_desc, rule_models)
SELECT 990001, 'Mock 随机积分抽奖策略', NULL
WHERE NOT EXISTS (
    SELECT 1 FROM strategy WHERE strategy_id = 990001
);

INSERT INTO strategy_award
    (strategy_id, award_id, award_title, award_subtitle,
     award_count, award_count_surplus, award_rate, rule_models, sort)
SELECT 990001, 101, 'Mock 随机积分', '100% 中奖，用于本地联调',
       10000, 10000, 1.0000, 'tree_luck_award', 1
WHERE NOT EXISTS (
    SELECT 1 FROM strategy_award
    WHERE strategy_id = 990001 AND award_id = 101
);

INSERT INTO raffle_activity_count
    (activity_count_id, total_count, day_count, month_count)
VALUES
    (99001, 20, 5, 10)
ON DUPLICATE KEY UPDATE
    total_count = 20,
    day_count = 5,
    month_count = 10;

INSERT INTO raffle_activity
    (activity_id, activity_name, activity_desc, begin_date_time,
     end_date_time, strategy_id, state)
VALUES
    (990001, 'Mock 本地联调活动', '签到、账户、抽奖链路联调专用',
     '2025-01-01 00:00:00', '2035-12-31 23:59:59', 990001, 'open')
ON DUPLICATE KEY UPDATE
    activity_name = 'Mock 本地联调活动',
    activity_desc = '签到、账户、抽奖链路联调专用',
    begin_date_time = '2025-01-01 00:00:00',
    end_date_time = '2035-12-31 23:59:59',
    strategy_id = 990001,
    state = 'open';

INSERT INTO raffle_activity_sku
    (sku, activity_id, activity_count_id, stock_count, stock_count_surplus, product_amount)
VALUES
    (99001, 990001, 99001, 10000, 10000, 100.00)
ON DUPLICATE KEY UPDATE
    activity_id = 990001,
    activity_count_id = 99001,
    stock_count = 10000,
    stock_count_surplus = 10000,
    product_amount = 100.00;

INSERT INTO daily_behavior_rebate
    (behavior_type, rebate_desc, rebate_type, rebate_config, state)
SELECT 'sign', 'Mock 签到赠送抽奖次数', 'sku', '99001', 'open'
WHERE NOT EXISTS (
    SELECT 1 FROM daily_behavior_rebate
    WHERE behavior_type = 'sign'
      AND rebate_type = 'sku'
      AND rebate_config = '99001'
);

COMMIT;

-- --------------------------------------------------------------------------
-- User shard big_market_01
-- --------------------------------------------------------------------------
USE big_market_01;
START TRANSACTION;

INSERT INTO raffle_activity_account
    (user_id, activity_id, total_count, total_count_surplus,
     day_count, day_count_surplus, month_count, month_count_surplus)
VALUES
    ('mock_user_001', 990001, 20, 20, 5, 5, 10, 10),
    ('mock_user_002', 990001, 20, 20, 5, 5, 10, 10)
ON DUPLICATE KEY UPDATE
    total_count = 20,
    total_count_surplus = 20,
    day_count = 5,
    day_count_surplus = 5,
    month_count = 10,
    month_count_surplus = 10;

INSERT INTO raffle_activity_account_day
    (user_id, activity_id, day, day_count, day_count_surplus)
VALUES
    ('mock_user_001', 990001, DATE_FORMAT(CURDATE(), '%Y-%m-%d'), 5, 5),
    ('mock_user_002', 990001, DATE_FORMAT(CURDATE(), '%Y-%m-%d'), 5, 5)
ON DUPLICATE KEY UPDATE
    day_count = 5,
    day_count_surplus = 5;

INSERT INTO raffle_activity_account_month
    (user_id, activity_id, month, month_count, month_count_surplus)
VALUES
    ('mock_user_001', 990001, DATE_FORMAT(CURDATE(), '%Y-%m'), 10, 10),
    ('mock_user_002', 990001, DATE_FORMAT(CURDATE(), '%Y-%m'), 10, 10)
ON DUPLICATE KEY UPDATE
    month_count = 10,
    month_count_surplus = 10;

INSERT INTO user_credit_account
    (user_id, total_amount, available_amount, account_status)
SELECT 'mock_user_001', 1000.00, 1000.00, 'open'
WHERE NOT EXISTS (
    SELECT 1 FROM user_credit_account WHERE user_id = 'mock_user_001'
);
UPDATE user_credit_account
SET total_amount = 1000.00, available_amount = 1000.00, account_status = 'open'
WHERE user_id = 'mock_user_001';

INSERT INTO user_credit_account
    (user_id, total_amount, available_amount, account_status)
SELECT 'mock_user_002', 1000.00, 1000.00, 'open'
WHERE NOT EXISTS (
    SELECT 1 FROM user_credit_account WHERE user_id = 'mock_user_002'
);
UPDATE user_credit_account
SET total_amount = 1000.00, available_amount = 1000.00, account_status = 'open'
WHERE user_id = 'mock_user_002';

COMMIT;

-- --------------------------------------------------------------------------
-- User shard big_market_02
-- --------------------------------------------------------------------------
USE big_market_02;
START TRANSACTION;

INSERT INTO raffle_activity_account
    (user_id, activity_id, total_count, total_count_surplus,
     day_count, day_count_surplus, month_count, month_count_surplus)
VALUES
    ('mock_user_003', 990001, 20, 20, 5, 5, 10, 10),
    ('mock_user_004', 990001, 20, 20, 5, 5, 10, 10)
ON DUPLICATE KEY UPDATE
    total_count = 20,
    total_count_surplus = 20,
    day_count = 5,
    day_count_surplus = 5,
    month_count = 10,
    month_count_surplus = 10;

INSERT INTO raffle_activity_account_day
    (user_id, activity_id, day, day_count, day_count_surplus)
VALUES
    ('mock_user_003', 990001, DATE_FORMAT(CURDATE(), '%Y-%m-%d'), 5, 5),
    ('mock_user_004', 990001, DATE_FORMAT(CURDATE(), '%Y-%m-%d'), 5, 5)
ON DUPLICATE KEY UPDATE
    day_count = 5,
    day_count_surplus = 5;

INSERT INTO raffle_activity_account_month
    (user_id, activity_id, month, month_count, month_count_surplus)
VALUES
    ('mock_user_003', 990001, DATE_FORMAT(CURDATE(), '%Y-%m'), 10, 10),
    ('mock_user_004', 990001, DATE_FORMAT(CURDATE(), '%Y-%m'), 10, 10)
ON DUPLICATE KEY UPDATE
    month_count = 10,
    month_count_surplus = 10;

INSERT INTO user_credit_account
    (user_id, total_amount, available_amount, account_status)
SELECT 'mock_user_003', 1000.00, 1000.00, 'open'
WHERE NOT EXISTS (
    SELECT 1 FROM user_credit_account WHERE user_id = 'mock_user_003'
);
UPDATE user_credit_account
SET total_amount = 1000.00, available_amount = 1000.00, account_status = 'open'
WHERE user_id = 'mock_user_003';

INSERT INTO user_credit_account
    (user_id, total_amount, available_amount, account_status)
SELECT 'mock_user_004', 1000.00, 1000.00, 'open'
WHERE NOT EXISTS (
    SELECT 1 FROM user_credit_account WHERE user_id = 'mock_user_004'
);
UPDATE user_credit_account
SET total_amount = 1000.00, available_amount = 1000.00, account_status = 'open'
WHERE user_id = 'mock_user_004';

COMMIT;
