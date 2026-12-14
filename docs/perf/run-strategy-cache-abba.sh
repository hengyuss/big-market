#!/usr/bin/env bash

set -euo pipefail

output_dir=${1:?usage: run-strategy-cache-abba.sh OUTPUT_DIR}
RABBIT_PASSWORD=${RABBIT_PASSWORD:-${RABBITMQ_PASSWORD:?Set RABBIT_PASSWORD or RABBITMQ_PASSWORD}}

compose_base=docs/dev-ops/docker-compose-perf.yml
compose_size=docs/dev-ops/docker-compose-perf-size.yml
db01_schema=big_market_baseline_run_01
db02_schema=big_market_baseline_run_02
db01_url="jdbc:mysql://127.0.0.1:3306/${db01_schema}?useUnicode=true&characterEncoding=utf8&autoReconnect=true&zeroDateTimeBehavior=convertToNull&serverTimezone=UTC&useSSL=true"
db02_url="jdbc:mysql://127.0.0.1:3306/${db02_schema}?useUnicode=true&characterEncoding=utf8&autoReconnect=true&zeroDateTimeBehavior=convertToNull&serverTimezone=UTC&useSSL=true"

mkdir -p "${output_dir}"

compose() {
  DB01_URL="${db01_url}" \
  DB02_URL="${db02_url}" \
  SEND_AWARD_CONSUMER_CONCURRENCY=4 \
  SEND_AWARD_BATCH_ENABLED=true \
  SEND_AWARD_BATCH_SIZE=5 \
  SEND_AWARD_BATCH_PREFETCH=5 \
  SEND_AWARD_TRANSACTION_BATCH_ENABLED=true \
  COMPLETION_BATCH_ENABLED=true \
  STRATEGY_CONFIG_LOCAL_CACHE_ENABLED="${strategy_cache_enabled:-false}" \
    docker compose -f "${compose_base}" -f "${compose_size}" "$@"
}

wait_for_health() {
  local deadline=$((SECONDS + 120))
  until curl -fsS http://127.0.0.1:8091/actuator/health \
      | jq -e '.status == "UP"' >/dev/null; do
    if (( SECONDS >= deadline )); then
      docker logs --tail 200 big-market-perf >&2
      echo "application did not become healthy" >&2
      exit 1
    fi
    sleep 2
  done
}

start_mode() {
  local enabled=$1
  strategy_cache_enabled=${enabled}
  compose up -d --force-recreate big-market-perf
  wait_for_health

  local actual
  actual=$(docker inspect big-market-perf \
    --format '{{range .Config.Env}}{{println .}}{{end}}' \
    | awk -F= '$1=="APP_CONFIG_STRATEGY_CONFIG_LOCAL_CACHE_ENABLED" {print $2}')
  if [[ "${actual}" != "${enabled}" ]]; then
    echo "cache flag mismatch: expected=${enabled} actual=${actual}" >&2
    exit 1
  fi

  # health=UP只表示功能可用；给连接池、消费者和调度线程一个短暂稳定时间。
  sleep 15
}

run_round() {
  local label=$1
  RABBIT_PASSWORD="${RABBIT_PASSWORD}" \
  DB01_SCHEMA="${db01_schema}" \
  DB02_SCHEMA="${db02_schema}" \
  EXPECTED_CONSUMERS=4 \
  EXPECTED_PREFETCH=5 \
  WRK_DURATION=30s \
    docs/perf/run-consumer-batch-round.sh "${label}" "${output_dir}"
}

# reset-run会删除并从黄金副本重建两个精确命名的工作库，因此先移除仍连接工作库的应用容器。
strategy_cache_enabled=false
compose down
docs/perf/fixed-baseline-dataset.sh reset-run \
  | tee "${output_dir}/reset-run.log"

start_mode false
run_round off-warmup-1
run_round off-warmup-2
run_round off-1

start_mode true
run_round on-warmup-1
run_round on-warmup-2
run_round on-1
run_round on-2

start_mode false
run_round off-warmup-3
run_round off-warmup-4
run_round off-2

echo "strategy cache paired block completed: ${output_dir}"
