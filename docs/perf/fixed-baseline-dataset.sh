#!/usr/bin/env bash

set -euo pipefail

action=${1:-create}
mysql_container=${MYSQL_CONTAINER:-lab_mysql}
mysql_user=${MYSQL_USER:-${MYSQL_USERNAME:-root}}
mysql_password=${MYSQL_PASSWORD:?MYSQL_PASSWORD must be set}

source_db01=${SOURCE_DB01:-big_market_01}
source_db02=${SOURCE_DB02:-big_market_02}
gold_db01=${GOLD_DB01:-big_market_baseline_gold_01}
gold_db02=${GOLD_DB02:-big_market_baseline_gold_02}
run_db01=${RUN_DB01:-big_market_baseline_run_01}
run_db02=${RUN_DB02:-big_market_baseline_run_02}

created_schemas=()

mysql_exec() {
  docker exec "${mysql_container}" mysql \
    "-u${mysql_user}" "-p${mysql_password}" -N -e "$1" 2>/dev/null
}

require_safe_schema_name() {
  local schema=$1
  if [[ ! "${schema}" =~ ^[A-Za-z0-9_]+$ ]]; then
    echo "unsafe schema name: ${schema}" >&2
    exit 1
  fi
}

schema_exists() {
  local schema=$1
  [[ "$(mysql_exec "SELECT COUNT(*) FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='${schema}';")" == "1" ]]
}

require_schema_exists() {
  local schema=$1
  if ! schema_exists "${schema}"; then
    echo "required schema does not exist: ${schema}" >&2
    exit 1
  fi
}

require_schema_absent() {
  local schema=$1
  if schema_exists "${schema}"; then
    echo "target schema already exists: ${schema}" >&2
    exit 1
  fi
}

cleanup_created_schemas() {
  local exit_code=$?
  if (( exit_code == 0 )); then
    return
  fi

  for schema in "${created_schemas[@]}"; do
    mysql_exec "DROP DATABASE IF EXISTS \`${schema}\`;" || true
  done
}

clone_schema() {
  local source_schema=$1
  local target_schema=$2
  local charset collation generated_sql

  read -r charset collation < <(
    mysql_exec "
      SELECT DEFAULT_CHARACTER_SET_NAME, DEFAULT_COLLATION_NAME
      FROM information_schema.SCHEMATA
      WHERE SCHEMA_NAME='${source_schema}';
    ")

  mysql_exec "
    CREATE DATABASE \`${target_schema}\`
      CHARACTER SET ${charset}
      COLLATE ${collation};
  "
  created_schemas+=("${target_schema}")

  generated_sql=$(mysql_exec "
    SELECT CONCAT(
      'CREATE TABLE \`${target_schema}\`.\`', TABLE_NAME,
      '\` LIKE \`${source_schema}\`.\`', TABLE_NAME, '\`; ',
      'INSERT INTO \`${target_schema}\`.\`', TABLE_NAME,
      '\` SELECT * FROM \`${source_schema}\`.\`', TABLE_NAME, '\`;'
    )
    FROM information_schema.TABLES
    WHERE TABLE_SCHEMA='${source_schema}'
      AND TABLE_TYPE='BASE TABLE'
    ORDER BY TABLE_NAME;
  ")

  {
    printf '%s\n' 'SET SESSION sql_log_bin=0;'
    printf '%s\n' 'SET FOREIGN_KEY_CHECKS=0;'
    printf '%s\n' "${generated_sql}"
    printf '%s\n' 'SET FOREIGN_KEY_CHECKS=1;'
  } | docker exec -i "${mysql_container}" mysql \
        "-u${mysql_user}" "-p${mysql_password}" 2>/dev/null

  while IFS= read -r table; do
    mysql_exec "ANALYZE TABLE \`${target_schema}\`.\`${table}\`;" >/dev/null
  done < <(
    mysql_exec "
      SELECT TABLE_NAME
      FROM information_schema.TABLES
      WHERE TABLE_SCHEMA='${target_schema}'
        AND TABLE_TYPE='BASE TABLE'
      ORDER BY TABLE_NAME;
    "
  )

  printf 'cloned\t%s\t%s\n' "${source_schema}" "${target_schema}"
}

verify_schema_pair() {
  local source_schema=$1
  local target_schema=$2
  local source_count target_count

  while IFS= read -r table; do
    source_count=$(mysql_exec "SELECT COUNT(*) FROM \`${source_schema}\`.\`${table}\`;")
    target_count=$(mysql_exec "SELECT COUNT(*) FROM \`${target_schema}\`.\`${table}\`;")
    if [[ "${source_count}" != "${target_count}" ]]; then
      echo "row count mismatch: ${source_schema}.${table}=${source_count} ${target_schema}.${table}=${target_count}" >&2
      exit 1
    fi
    printf 'verified\t%s\t%s\t%s\n' "${target_schema}" "${table}" "${target_count}"
  done < <(
    mysql_exec "
      SELECT TABLE_NAME
      FROM information_schema.TABLES
      WHERE TABLE_SCHEMA='${source_schema}'
        AND TABLE_TYPE='BASE TABLE'
      ORDER BY TABLE_NAME;
    "
  )
}

assert_run_schemas_inactive() {
  local app_env
  app_env=$(docker inspect big-market-perf \
    --format '{{range .Config.Env}}{{println .}}{{end}}' 2>/dev/null || true)

  if [[ "${app_env}" == *"/${run_db01}?"* || "${app_env}" == *"/${run_db02}?"* ]]; then
    echo "application still points to run schemas; stop or recreate it before reset" >&2
    exit 1
  fi
}

print_manifest() {
  mysql_exec "
    SELECT
      TABLE_SCHEMA,
      COUNT(*) AS table_count,
      ROUND(SUM(DATA_LENGTH + INDEX_LENGTH) / 1024 / 1024, 1) AS allocated_mib,
      SUM(TABLE_ROWS) AS estimated_rows
    FROM information_schema.TABLES
    WHERE TABLE_SCHEMA IN (
      '${gold_db01}', '${gold_db02}',
      '${run_db01}', '${run_db02}'
    )
    GROUP BY TABLE_SCHEMA
    ORDER BY TABLE_SCHEMA;
  "
}

for schema in \
  "${source_db01}" "${source_db02}" \
  "${gold_db01}" "${gold_db02}" \
  "${run_db01}" "${run_db02}"; do
  require_safe_schema_name "${schema}"
done

case "${action}" in
  create)
    require_schema_exists "${source_db01}"
    require_schema_exists "${source_db02}"
    require_schema_absent "${gold_db01}"
    require_schema_absent "${gold_db02}"
    require_schema_absent "${run_db01}"
    require_schema_absent "${run_db02}"

    trap cleanup_created_schemas EXIT
    clone_schema "${source_db01}" "${gold_db01}"
    clone_schema "${source_db02}" "${gold_db02}"
    verify_schema_pair "${source_db01}" "${gold_db01}"
    verify_schema_pair "${source_db02}" "${gold_db02}"

    clone_schema "${gold_db01}" "${run_db01}"
    clone_schema "${gold_db02}" "${run_db02}"
    verify_schema_pair "${gold_db01}" "${run_db01}"
    verify_schema_pair "${gold_db02}" "${run_db02}"
    trap - EXIT
    print_manifest
    ;;

  reset-run)
    require_schema_exists "${gold_db01}"
    require_schema_exists "${gold_db02}"
    assert_run_schemas_inactive

    mysql_exec "DROP DATABASE IF EXISTS \`${run_db01}\`;"
    mysql_exec "DROP DATABASE IF EXISTS \`${run_db02}\`;"
    trap cleanup_created_schemas EXIT
    clone_schema "${gold_db01}" "${run_db01}"
    clone_schema "${gold_db02}" "${run_db02}"
    verify_schema_pair "${gold_db01}" "${run_db01}"
    verify_schema_pair "${gold_db02}" "${run_db02}"
    trap - EXIT
    print_manifest
    ;;

  verify)
    require_schema_exists "${gold_db01}"
    require_schema_exists "${gold_db02}"
    require_schema_exists "${run_db01}"
    require_schema_exists "${run_db02}"
    verify_schema_pair "${gold_db01}" "${run_db01}"
    verify_schema_pair "${gold_db02}" "${run_db02}"
    print_manifest
    ;;

  *)
    echo "usage: $0 {create|reset-run|verify}" >&2
    exit 1
    ;;
esac
