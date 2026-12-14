#!/usr/bin/env bash

set -euo pipefail

mysql_container=${MYSQL_CONTAINER:-lab_mysql}
mysql_user=${MYSQL_USER:-${MYSQL_USERNAME:-root}}
mysql_password=${MYSQL_PASSWORD:?MYSQL_PASSWORD must be set}
historical_cutoff=${HISTORICAL_CUTOFF:-2026-12-01 15:50:52.999999}

mysql_exec() {
  docker exec "${mysql_container}" mysql \
    "-u${mysql_user}" "-p${mysql_password}" -N -e "$1" 2>/dev/null
}

clone_schema() {
  local source_schema=$1
  local target_schema=$2
  local mode=$3
  local generated_sql

  mysql_exec "CREATE DATABASE \`${target_schema}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"

  generated_sql=$(mysql_exec "
    SELECT CONCAT(
      'CREATE TABLE \`${target_schema}\`.\`', TABLE_NAME,
      '\` LIKE \`${source_schema}\`.\`', TABLE_NAME, '\`; ',
      'INSERT INTO \`${target_schema}\`.\`', TABLE_NAME,
      '\` SELECT * FROM \`${source_schema}\`.\`', TABLE_NAME, '\`',
      CASE
        WHEN '${mode}' = 'small'
         AND (TABLE_NAME = 'task'
              OR TABLE_NAME LIKE 'user_raffle_order\\_%'
              OR TABLE_NAME LIKE 'user_award_record\\_%')
          THEN CONCAT(' WHERE create_time <= ', QUOTE('${historical_cutoff}'))
        ELSE ''
      END,
      ';'
    )
    FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = '${source_schema}'
      AND TABLE_TYPE = 'BASE TABLE'
    ORDER BY TABLE_NAME;
  ")

  {
    printf '%s\n' 'SET SESSION sql_log_bin=0;'
    printf '%s\n' 'SET FOREIGN_KEY_CHECKS=0;'
    printf '%s\n' "${generated_sql}"
    printf '%s\n' 'SET FOREIGN_KEY_CHECKS=1;'
  } | docker exec -i "${mysql_container}" mysql \
        "-u${mysql_user}" "-p${mysql_password}" 2>/dev/null

  printf 'cloned %s -> %s (%s)\n' "${source_schema}" "${target_schema}" "${mode}"
}

for schema in \
  big_market_size_s_01 \
  big_market_size_s_02 \
  big_market_size_l_01 \
  big_market_size_l_02; do
  if [[ "$(mysql_exec "SELECT COUNT(*) FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='${schema}';")" != "0" ]]; then
    echo "target schema already exists: ${schema}" >&2
    exit 1
  fi
done

clone_schema big_market_01 big_market_size_s_01 small
clone_schema big_market_02 big_market_size_s_02 small
clone_schema big_market_01 big_market_size_l_01 large
clone_schema big_market_02 big_market_size_l_02 large
