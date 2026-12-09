#!/usr/bin/env bash
# Seed 120k external_event rows and compare the idempotency lookup before and after
# the composite index (source, place_name, start_time, trip_id).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="${1:-$ROOT/docs/measurements/external-event-index.txt}"
MYSQL_HOST="${MYSQL_HOST:-127.0.0.1}"
MYSQL_PORT="${MYSQL_PORT:-3306}"
MYSQL_USER="${MYSQL_USER:-trip}"
MYSQL_PWD="${MYSQL_PWD:-trip}"
MYSQL_DB="${MYSQL_DB:-trip_bench}"
mkdir -p "$(dirname "$OUT")"

mysql_exec() {
  mysql --protocol=TCP -h"$MYSQL_HOST" -P"$MYSQL_PORT" -u"$MYSQL_USER" -p"$MYSQL_PWD" -N -B "$MYSQL_DB" "$@"
}

# One client session, 100 executions. Avoids spawning a process per query.
session_avg_ms() {
  local query="$1"
  local sql="SELECT NOW(6);"$'\n'
  local i
  for i in $(seq 1 100); do
    sql+="$query"$'\n'
  done
  sql+="SELECT NOW(6);"
  python3 -c 'import sys
lines=[line.strip() for line in sys.stdin if line.strip()]
start, end = lines[0], lines[-1]
from datetime import datetime
fmt="%Y-%m-%d %H:%M:%S.%f"
delta=(datetime.strptime(end, fmt)-datetime.strptime(start, fmt)).total_seconds()*1000/100
print(f"{delta:.3f}")' < <(mysql_exec -e "$sql")
}

mysql --protocol=TCP -h"$MYSQL_HOST" -P"$MYSQL_PORT" -u"$MYSQL_USER" -p"$MYSQL_PWD" -e \
  "CREATE DATABASE IF NOT EXISTS \`$MYSQL_DB\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"

mysql_exec <<'SQL'
DROP TABLE IF EXISTS external_event;
DROP TABLE IF EXISTS digits;
CREATE TABLE digits (d INT NOT NULL PRIMARY KEY);
INSERT INTO digits (d) VALUES (0),(1),(2),(3),(4),(5),(6),(7),(8),(9);
CREATE TABLE external_event (
  id BIGINT NOT NULL AUTO_INCREMENT,
  event_type VARCHAR(32) NOT NULL,
  title VARCHAR(200) NOT NULL,
  place_name VARCHAR(160) NULL,
  severity VARCHAR(16) NOT NULL,
  start_time DATETIME(3) NOT NULL,
  end_time DATETIME(3) NOT NULL,
  source VARCHAR(80) NULL,
  trip_id BIGINT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id)
) ENGINE=InnoDB;
INSERT INTO external_event (event_type, title, place_name, severity, start_time, end_time, source, trip_id, created_at)
SELECT
  'WEATHER',
  CONCAT('t', n.n),
  CONCAT('place-', n.n % 4000),
  'LOW',
  TIMESTAMPADD(MINUTE, n.n % 30000, '2024-01-01 00:00:00'),
  TIMESTAMPADD(MINUTE, (n.n % 30000) + 90, '2024-01-01 00:00:00'),
  CONCAT('weathercn-', n.n % 40),
  (n.n % 250) + 1,
  NOW(3)
FROM (
  SELECT a.d + b.d * 10 + c.d * 100 + d.d * 1000 + e.d * 10000 AS n
  FROM digits a, digits b, digits c, digits d, digits e
) n;
INSERT INTO external_event (event_type, title, place_name, severity, start_time, end_time, source, trip_id, created_at)
SELECT
  'WEATHER',
  CONCAT('t', n.n),
  CONCAT('place-', n.n % 4000),
  'LOW',
  TIMESTAMPADD(MINUTE, n.n % 30000, '2024-01-01 00:00:00'),
  TIMESTAMPADD(MINUTE, (n.n % 30000) + 90, '2024-01-01 00:00:00'),
  CONCAT('weathercn-', n.n % 40),
  (n.n % 250) + 1,
  NOW(3)
FROM (
  SELECT 100000 + a.d + b.d * 10 + c.d * 100 + d.d * 1000 + e.d * 10000 AS n
  FROM digits a, digits b, digits c, digits d, digits e
) n
WHERE n.n < 120000;
SQL

ROWS="$(mysql_exec -e 'SELECT COUNT(*) FROM external_event;')"
# n = 12345 -> source weathercn-(12345%40)=weathercn-25, place place-(12345%4000)=place-345,
# start = 2024-01-01 + 12345 minutes = 2024-01-09 13:45:00, trip (12345%250)+1 = 96
QUERY="SELECT id FROM external_event WHERE source='weathercn-25' AND place_name='place-345' AND start_time='2024-01-09 13:45:00' AND trip_id=96;"

explain_before="$(mysql_exec -e "EXPLAIN $QUERY")"
analyze_before="$(mysql_exec -e "EXPLAIN ANALYZE $QUERY")"
time_before="$(session_avg_ms "$QUERY")"

mysql_exec -e "ALTER TABLE external_event ADD INDEX idx_external_event_idempotency (source, place_name, start_time, trip_id);"
explain_after="$(mysql_exec -e "EXPLAIN $QUERY")"
analyze_after="$(mysql_exec -e "EXPLAIN ANALYZE $QUERY")"
time_after="$(session_avg_ms "$QUERY")"
hits="$(mysql_exec -e "$QUERY" | wc -l)"

{
  echo "rows=$ROWS"
  echo "hits=$hits"
  echo "query=$QUERY"
  echo "loops=100"
  echo "session_avg_ms_before_index=$time_before"
  echo "session_avg_ms_after_index=$time_after"
  echo "EXPLAIN_BEFORE"
  echo "$explain_before"
  echo "EXPLAIN_ANALYZE_BEFORE"
  echo "$analyze_before"
  echo "EXPLAIN_AFTER"
  echo "$explain_after"
  echo "EXPLAIN_ANALYZE_AFTER"
  echo "$analyze_after"
} | tee "$OUT"
echo "wrote $OUT"
