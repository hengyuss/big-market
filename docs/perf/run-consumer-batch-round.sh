#!/usr/bin/env bash

set -euo pipefail

label=${1:?usage: run-consumer-batch-round.sh LABEL OUTPUT_DIR}
output_dir=${2:?usage: run-consumer-batch-round.sh LABEL OUTPUT_DIR}

RABBIT_PASSWORD=${RABBIT_PASSWORD:-${RABBITMQ_PASSWORD:?Set RABBIT_PASSWORD or RABBITMQ_PASSWORD}}

rabbit_user=${RABBIT_USER:-${RABBITMQ_USERNAME:-admin}}
mysql_password=${MYSQL_PASSWORD:?MYSQL_PASSWORD must be set}
queue_url=http://127.0.0.1:15672/api/queues/%2F/send_award
dlq_url=http://127.0.0.1:15672/api/queues/%2F/send_award_dlq
redis_stock_key=big_market_strategy_award_count_key_980001_101
target_stock=${TARGET_STOCK:-60000}
expected_consumers=${EXPECTED_CONSUMERS:-4}
expected_prefetch=${EXPECTED_PREFETCH:-5}
db01_schema=${DB01_SCHEMA:-big_market_01}
db02_schema=${DB02_SCHEMA:-big_market_02}
wrk_duration=${WRK_DURATION:-30s}
settle_timeout_seconds=${SETTLE_TIMEOUT_SECONDS:-180}
max_dirty_pages_before_run=${MAX_DIRTY_PAGES_BEFORE_RUN:-128}

mkdir -p "${output_dir}"

mysql_exec() {
  docker exec lab_mysql mysql "-u${MYSQL_USER:-${MYSQL_USERNAME:-root}}" "-p${mysql_password}" -N -e "$1" 2>/dev/null
}

wait_for_mysql_settle() {
  local deadline=$((SECONDS + settle_timeout_seconds))
  local dirty_pages pending_data_fsyncs pending_log_fsyncs

  while true; do
    read -r dirty_pages pending_data_fsyncs pending_log_fsyncs < <(
      mysql_exec "
        SELECT
          MAX(IF(Variable_name='Innodb_buffer_pool_pages_dirty', Variable_value, NULL)),
          MAX(IF(Variable_name='Innodb_data_pending_fsyncs', Variable_value, NULL)),
          MAX(IF(Variable_name='Innodb_os_log_pending_fsyncs', Variable_value, NULL))
        FROM performance_schema.global_status
        WHERE Variable_name IN (
          'Innodb_buffer_pool_pages_dirty',
          'Innodb_data_pending_fsyncs',
          'Innodb_os_log_pending_fsyncs'
        );
      ")

    if (( dirty_pages <= max_dirty_pages_before_run )) \
      && (( pending_data_fsyncs == 0 )) \
      && (( pending_log_fsyncs == 0 )); then
      return
    fi

    if (( SECONDS >= deadline )); then
      echo "MySQL did not settle: dirty_pages=${dirty_pages} pending_data_fsyncs=${pending_data_fsyncs} pending_log_fsyncs=${pending_log_fsyncs}" >&2
      exit 1
    fi

    sleep 2
  done
}

queue_json() {
  curl -fsS -u "${rabbit_user}:${RABBIT_PASSWORD}" "${queue_url}"
}

queue_before=$(queue_json)
ready_before=$(printf '%s' "${queue_before}" | jq -r '.messages_ready')
unacked_before=$(printf '%s' "${queue_before}" | jq -r '.messages_unacknowledged')
consumers=$(printf '%s' "${queue_before}" | jq -r '.consumers')
prefetch=$(printf '%s' "${queue_before}" | jq -c '[.consumer_details[].prefetch_count]')
prefetch_matches=$(printf '%s' "${queue_before}" | jq -r \
  --argjson expected "${expected_prefetch}" \
  '[.consumer_details[].prefetch_count] | all(. == $expected)')

if [[ "${ready_before}" != "0" || "${unacked_before}" != "0" ]]; then
  echo "queue is not empty: ready=${ready_before} unacked=${unacked_before}" >&2
  exit 1
fi
if [[ "${consumers}" != "${expected_consumers}" || "${prefetch_matches}" != "true" ]]; then
  echo "unexpected consumers/prefetch: consumers=${consumers} prefetch=${prefetch}" >&2
  exit 1
fi

# 连续写压测会留下后台刷页债务。每轮从相同的低脏页状态开始，避免把上一轮
# page cleaner I/O误判为本轮参数或代码差异。
wait_for_mysql_settle

mysql_exec "UPDATE big_market.strategy_award SET award_count_surplus=${target_stock} WHERE strategy_id=980001 AND award_id=101;"
docker exec big-market-redis redis-cli SET "${redis_stock_key}" "${target_stock}" >/dev/null

mysql_stock_before=$(mysql_exec "SELECT award_count_surplus FROM big_market.strategy_award WHERE strategy_id=980001 AND award_id=101;")
redis_stock_before=$(docker exec big-market-redis redis-cli GET "${redis_stock_key}")
if [[ "${mysql_stock_before}" != "${target_stock}" || "${redis_stock_before}" != "${target_stock}" ]]; then
  echo "stock reset failed: mysql=${mysql_stock_before} redis=${redis_stock_before}" >&2
  exit 1
fi

mysql_exec "
  UPDATE ${db01_schema}.raffle_activity_account
  SET total_count_surplus=total_count,
      day_count_surplus=day_count,
      month_count_surplus=month_count
  WHERE activity_id=980001;
  UPDATE ${db02_schema}.raffle_activity_account
  SET total_count_surplus=total_count,
      day_count_surplus=day_count,
      month_count_surplus=month_count
  WHERE activity_id=980001;
  UPDATE ${db01_schema}.raffle_activity_account_day
  SET day_count_surplus=day_count
  WHERE activity_id=980001;
  UPDATE ${db02_schema}.raffle_activity_account_day
  SET day_count_surplus=day_count
  WHERE activity_id=980001;
  UPDATE ${db01_schema}.raffle_activity_account_month
  SET month_count_surplus=month_count
  WHERE activity_id=980001;
  UPDATE ${db02_schema}.raffle_activity_account_month
  SET month_count_surplus=month_count
  WHERE activity_id=980001;
"

read -r max_id_db01 max_id_db02 < <(
  mysql_exec "SELECT (SELECT COALESCE(MAX(id),0) FROM ${db01_schema}.task), (SELECT COALESCE(MAX(id),0) FROM ${db02_schema}.task);"
)

dlq_before=$(curl -fsS -u "${rabbit_user}:${RABBIT_PASSWORD}" "${dlq_url}" | jq -r '.messages_ready')
publish_before=$(printf '%s' "${queue_before}" | jq -r '.message_stats.publish // 0')
ack_before=$(printf '%s' "${queue_before}" | jq -r '.message_stats.ack // 0')

mysql_exec "TRUNCATE TABLE performance_schema.events_statements_summary_by_digest; TRUNCATE TABLE performance_schema.events_transactions_summary_global_by_event_name; TRUNCATE TABLE performance_schema.events_waits_summary_global_by_event_name; TRUNCATE TABLE performance_schema.file_summary_by_event_name;"

mysql_exec "SHOW GLOBAL STATUS WHERE Variable_name IN ('Innodb_buffer_pool_read_requests','Innodb_buffer_pool_reads','Innodb_buffer_pool_wait_free','Innodb_data_reads','Innodb_data_read');" \
  > "${output_dir}/${label}-innodb-before.tsv"

started_iso=$(date --iso-8601=seconds)
started_ms=$(date +%s%3N)
samples_file=${output_dir}/${label}-queue.tsv
wrk_file=${output_dir}/${label}-wrk.txt

printf 'phase\ttimestamp_ms\tready\tunacked\tpublish\tack\n' > "${samples_file}"

sample_queue() {
  local phase=$1
  local now_ms queue
  now_ms=$(date +%s%3N)
  queue=$(queue_json)
  printf '%s\t%s\t%s\t%s\t%s\t%s\n' \
    "${phase}" \
    "${now_ms}" \
    "$(printf '%s' "${queue}" | jq -r '.messages_ready')" \
    "$(printf '%s' "${queue}" | jq -r '.messages_unacknowledged')" \
    "$(printf '%s' "${queue}" | jq -r '.message_stats.publish // 0')" \
    "$(printf '%s' "${queue}" | jq -r '.message_stats.ack // 0')" \
    >> "${samples_file}"
}

wrk -t2 -c20 -d"${wrk_duration}" --timeout 3s --latency \
  -s docs/perf/wrk-draw.lua \
  http://127.0.0.1:8091 -- 2 0 \
  > "${wrk_file}" 2>&1 &
wrk_pid=$!

while kill -0 "${wrk_pid}" 2>/dev/null; do
  sample_queue load
  sleep 1
done
wait "${wrk_pid}"
wrk_ended_ms=$(date +%s%3N)

for _ in $(seq 1 300); do
  sample_queue drain
  last_ready=$(tail -n 1 "${samples_file}" | cut -f3)
  last_unacked=$(tail -n 1 "${samples_file}" | cut -f4)
  if [[ "${last_ready}" == "0" && "${last_unacked}" == "0" ]]; then
    break
  fi
  sleep 1
done

if [[ "${last_ready}" != "0" || "${last_unacked}" != "0" ]]; then
  echo "queue did not drain in 300 seconds" >&2
  exit 1
fi

finished_ms=$(date +%s%3N)
queue_after=$(queue_json)
publish_after=$(printf '%s' "${queue_after}" | jq -r '.message_stats.publish // 0')
ack_after=$(printf '%s' "${queue_after}" | jq -r '.message_stats.ack // 0')
dlq_after=$(curl -fsS -u "${rabbit_user}:${RABBIT_PASSWORD}" "${dlq_url}" | jq -r '.messages_ready')

mysql_stock_after=$(mysql_exec "SELECT award_count_surplus FROM big_market.strategy_award WHERE strategy_id=980001 AND award_id=101;")
redis_stock_after=$(docker exec big-market-redis redis-cli GET "${redis_stock_key}")

mysql_exec "SELECT 'db01', COUNT(*), SUM(state='completed'), SUM(state='fail'), SUM(state='processing'), SUM(state='dead') FROM ${db01_schema}.task WHERE id>${max_id_db01} UNION ALL SELECT 'db02', COUNT(*), SUM(state='completed'), SUM(state='fail'), SUM(state='processing'), SUM(state='dead') FROM ${db02_schema}.task WHERE id>${max_id_db02};" \
  > "${output_dir}/${label}-task-delta.tsv"

mysql_exec "SELECT EVENT_NAME, COUNT_STAR, ROUND(SUM_TIMER_WAIT/1000000000000,6), ROUND(AVG_TIMER_WAIT/1000000000,6), ROUND(MAX_TIMER_WAIT/1000000000,6) FROM performance_schema.events_transactions_summary_global_by_event_name ORDER BY EVENT_NAME;" \
  > "${output_dir}/${label}-transactions.tsv"

mysql_exec "SELECT COALESCE(SUM(COUNT_STAR),0), ROUND(COALESCE(SUM(SUM_TIMER_WAIT),0)/1000000000000,6) FROM performance_schema.events_statements_summary_by_digest WHERE DIGEST_TEXT='COMMIT';" \
  > "${output_dir}/${label}-commit.tsv"

mysql_exec "SELECT SCHEMA_NAME, LEFT(DIGEST_TEXT,240), COUNT_STAR, SUM_ROWS_AFFECTED, ROUND(SUM_TIMER_WAIT/1000000000000,6), ROUND(AVG_TIMER_WAIT/1000000000,6), ROUND(MAX_TIMER_WAIT/1000000000,6) FROM performance_schema.events_statements_summary_by_digest WHERE DIGEST_TEXT IS NOT NULL ORDER BY SUM_TIMER_WAIT DESC LIMIT 30;" \
  > "${output_dir}/${label}-top-digests.tsv"

# 精确记录静态策略配置查询；缓存开启后它们通常会跌出Top 30，不能用“榜单中没看到”代替计数。
mysql_exec "SELECT SCHEMA_NAME, DIGEST_TEXT, COUNT_STAR, ROUND(SUM_TIMER_WAIT/1000000000000,6) FROM performance_schema.events_statements_summary_by_digest WHERE DIGEST_TEXT IN ('SELECT * FROM \`strategy\` WHERE \`strategy_id\` = ?', 'SELECT \`rule_models\` FROM \`strategy_award\` WHERE \`strategy_id\` = ? AND \`award_id\` = ?', 'SELECT * FROM \`rule_tree\` WHERE \`tree_id\` = ?', 'SELECT * FROM \`rule_tree_node\` WHERE \`tree_id\` = ?', 'SELECT * FROM \`rule_tree_node_line\` WHERE \`tree_id\` = ?') ORDER BY DIGEST_TEXT, SCHEMA_NAME;" \
  > "${output_dir}/${label}-static-config-digests.tsv"

mysql_exec "SHOW GLOBAL STATUS WHERE Variable_name IN ('Innodb_buffer_pool_pages_dirty','Innodb_data_pending_fsyncs','Innodb_os_log_pending_fsyncs','Innodb_row_lock_current_waits','Innodb_log_waits','Threads_connected','Threads_running');" \
  > "${output_dir}/${label}-mysql-status.tsv"

mysql_exec "SHOW GLOBAL STATUS WHERE Variable_name IN ('Innodb_buffer_pool_read_requests','Innodb_buffer_pool_reads','Innodb_buffer_pool_wait_free','Innodb_data_reads','Innodb_data_read');" \
  > "${output_dir}/${label}-innodb-after.tsv"

mysql_exec "SELECT EVENT_NAME, COUNT_STAR, ROUND(SUM_TIMER_WAIT/1000000000000,6), SUM_NUMBER_OF_BYTES_READ, SUM_NUMBER_OF_BYTES_WRITE FROM performance_schema.file_summary_by_event_name WHERE EVENT_NAME LIKE 'wait/io/file/innodb/%' OR EVENT_NAME LIKE 'wait/io/file/sql/binlog%' ORDER BY SUM_TIMER_WAIT DESC;" \
  > "${output_dir}/${label}-file-waits.tsv"

docker logs --since "${started_iso}" big-market-perf 2>&1 \
  | rg -i 'deadlock|duplicate|批量发放失败|事务批次重试耗尽|逐条降级|error|exception|reject|channel.*closed' \
  > "${output_dir}/${label}-error.log" || true

peak_ready=$(awk -F '\t' 'NR>1 && $3>max {max=$3} END {print max+0}' "${samples_file}")
post_peak_ready=$(awk -F '\t' '$1=="drain" && $3>max {max=$3} END {print max+0}' "${samples_file}")
drain_seconds=$(awk -v end_ms="${wrk_ended_ms}" -F '\t' '$1=="drain" && $3==0 && $4==0 {printf "%.3f", ($2-end_ms)/1000; exit}' "${samples_file}")

{
  echo "label=${label}"
  echo "started_ms=${started_ms}"
  echo "finished_ms=${finished_ms}"
  echo "consumers=${consumers}"
  echo "prefetch=${prefetch}"
  echo "db01_schema=${db01_schema}"
  echo "db02_schema=${db02_schema}"
  echo "wrk_duration=${wrk_duration}"
  echo "mysql_stock=${mysql_stock_before}->${mysql_stock_after}"
  echo "redis_stock=${redis_stock_before}->${redis_stock_after}"
  echo "publish_delta=$((publish_after-publish_before))"
  echo "ack_delta=$((ack_after-ack_before))"
  echo "dlq=${dlq_before}->${dlq_after}"
  echo "peak_ready=${peak_ready}"
  echo "post_peak_ready=${post_peak_ready}"
  echo "drain_seconds=${drain_seconds}"
  echo "error_lines=$(wc -l < "${output_dir}/${label}-error.log")"
  echo "task_delta:"
  cat "${output_dir}/${label}-task-delta.tsv"
  echo "explicit_commit:"
  cat "${output_dir}/${label}-commit.tsv"
  echo "transactions:"
  cat "${output_dir}/${label}-transactions.tsv"
} | tee "${output_dir}/${label}-summary.txt"

cat "${wrk_file}"
