package com.hengyuss.types.common;

public class Constants {

    public final static String SPLIT = ",";
    public final static String SPACE = " ";
    public final static String COLON = ":";
    public final static String UNDERLINE = "_";

    public static class RedisKey {

      public static final String STRATEGY_RULE_WEIGHT_KEY = "strategy_rule_weight_key_";
      public static final String USER_CREDIT_ACCOUNT_LOCK = "user_credit_account_lock_";
      public static final String ACTIVITY_ACCOUNT_UPDATE_LOCK = "activity_account_update_lock_";

      public static String ACTIVITY_SKU_COUNT_QUERY_DIRTY_KEY = "big_market_activity_sku_stock_dirty_set_v2";
      public static String ACTIVITY_SKU_COUNT_QUERY_PROCESSING_OWNER_KEY = "big_market_activity_sku_stock_processing_owner_hash_v2";
      public static String ACTIVITY_SKU_COUNT_QUERY_PROCESSING_DEADLINE_KEY = "big_market_activity_sku_stock_processing_deadline_zset_v2";

      public static final String AWARD_COUNT_QUERY_DIRTY_KEY = "big_market_strategy_award_stock_dirty_set_v2";
      public static final String AWARD_COUNT_QUERY_PROCESSING_OWNER_KEY = "big_market_award_stock_processing_owner_hash_v2";
      public static final String AWARD_COUNT_QUERY_PROCESSING_DEADLINE_KEY = "big_market_award_stock_processing_deadline_zset_v2";
      public static final String AWARD_COUNT_QUERY_RETRY_COUNT_KEY =
          "big_market_award_stock_retry_count_hash_v2";
      public static final String AWARD_COUNT_QUERY_DEAD_KEY =
          "big_market_award_stock_dead_set_v2";
      public static final String AWARD_COUNT_QUERY_DEAD_REASON_KEY =
          "big_market_award_stock_dead_reason_hash_v2";
      public static final String AWARD_COUNT_QUERY_DEAD_TIME_KEY =
          "big_market_award_stock_dead_time_zset_v2";

        public static String ACTIVITY_SKU_STOCK_COUNT_KEY = "big_market_activity_sku_stock_count_key_";
        public static String STRATEGY_AWARD_KEY = "big_market_strategy_award_key_";
        public static String STRATEGY_AWARD_LIST_KEY = "big_market_strategy_award_list_key_";
        public static String STRATEGY_RATE_TABLE_KEY = "big_market_strategy_rate_table_key_";
        public static String STRATEGY_RATE_RANGE_KEY = "big_market_strategy_rate_range_key_";
        public static String STRATEGY_AWARD_COUNT_KEY = "big_market_strategy_award_count_key_";
        public static String ACTIVITY_KEY = "big_market_activity_key_";
        public static String ACTIVITY_COUNT_KEY = "big_market_activity_count_key_";

      public static String ACTIVITY_SKU_COUNT_QUERY_RETRY_COUNT_KEY =
          "big_market_activity_sku_stock_retry_count_hash_v2";

      public static String ACTIVITY_SKU_COUNT_QUERY_DEAD_KEY =
          "big_market_activity_sku_stock_dead_set_v2";

      public static String ACTIVITY_SKU_COUNT_QUERY_DEAD_REASON_KEY =
          "big_market_activity_sku_stock_dead_reason_hash_v2";

      public static String ACTIVITY_SKU_COUNT_QUERY_DEAD_TIME_KEY =
          "big_market_activity_sku_stock_dead_time_zset_v2";

    }


}
