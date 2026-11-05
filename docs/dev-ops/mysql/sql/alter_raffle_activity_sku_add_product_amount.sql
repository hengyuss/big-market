-- One-time migration for an existing big_market database.
USE big_market;

ALTER TABLE raffle_activity_sku
    ADD COLUMN product_amount DECIMAL(10, 2) NULL COMMENT '商品金额【积分】'
    AFTER stock_count_surplus;

-- Known development data. Change these amounts when your local SKUs differ.
UPDATE raffle_activity_sku SET product_amount = 1.68 WHERE sku = 9011;
UPDATE raffle_activity_sku SET product_amount = 100.00 WHERE sku = 99001;
UPDATE raffle_activity_sku SET product_amount = 0.00 WHERE product_amount IS NULL;

ALTER TABLE raffle_activity_sku
    MODIFY COLUMN product_amount DECIMAL(10, 2) NOT NULL COMMENT '商品金额【积分】';
