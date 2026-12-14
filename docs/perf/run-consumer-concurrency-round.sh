#!/usr/bin/env bash

set -euo pipefail

concurrency=${1:?usage: run-consumer-concurrency-round.sh CONCURRENCY LABEL OUTPUT_DIR}
label=${2:?usage: run-consumer-concurrency-round.sh CONCURRENCY LABEL OUTPUT_DIR}
output_dir=${3:?usage: run-consumer-concurrency-round.sh CONCURRENCY LABEL OUTPUT_DIR}
mysql_user=${MYSQL_USER:-${MYSQL_USERNAME:-root}}
mysql_password=${MYSQL_PASSWORD:?MYSQL_PASSWORD must be set}

mkdir -p "${output_dir}"

stats_file=${output_dir}/${label}-docker-stats.tsv
mysql_live_file=${output_dir}/${label}-mysql-live.tsv

monitor_docker_stats() {
  printf 'timestamp_ms\tcontainer\tcpu\tmemory\n' > "${stats_file}"
  while true; do
    local now_ms
    now_ms=$(date +%s%3N)
    docker stats --no-stream --format '{{.Name}}\t{{.CPUPerc}}\t{{.MemUsage}}' \
      big-market-perf lab_mysql \
      | awk -v timestamp_ms="${now_ms}" 'BEGIN {OFS="\t"} {print timestamp_ms, $0}' \
      >> "${stats_file}" || true
    sleep 1
  done
}

monitor_docker_stats &
stats_pid=$!

monitor_mysql() {
  printf 'timestamp_ms\tthreads_running\tthreads_connected\trow_lock_waits\tlog_waits\n' \
    > "${mysql_live_file}"
  while true; do
    printf '%s\t' "$(date +%s%3N)" >> "${mysql_live_file}"
    docker exec lab_mysql mysql "-u${mysql_user}" "-p${mysql_password}" -N -e "
      SELECT
        MAX(IF(Variable_name='Threads_running', Variable_value, NULL)),
        MAX(IF(Variable_name='Threads_connected', Variable_value, NULL)),
        MAX(IF(Variable_name='Innodb_row_lock_current_waits', Variable_value, NULL)),
        MAX(IF(Variable_name='Innodb_log_waits', Variable_value, NULL))
      FROM performance_schema.global_status
      WHERE Variable_name IN (
        'Threads_running',
        'Threads_connected',
        'Innodb_row_lock_current_waits',
        'Innodb_log_waits'
      );
    " 2>/dev/null >> "${mysql_live_file}" || true
    sleep 1
  done
}

monitor_mysql &
mysql_monitor_pid=$!

cleanup() {
  kill "${stats_pid}" "${mysql_monitor_pid}" 2>/dev/null || true
  wait "${stats_pid}" "${mysql_monitor_pid}" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

EXPECTED_CONSUMERS=${concurrency} \
  docs/perf/run-consumer-batch-round.sh "${label}" "${output_dir}"

cleanup
trap - EXIT INT TERM
