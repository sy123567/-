#!/usr/bin/env bash
# Re-run the three JMeter plans. Requires MySQL trip/trip on 127.0.0.1:3306
# database trip_bench with 120000 external_event rows, Redis on 6379, and the
# app already listening on 8080 with PERF_ENABLED=true.
# JDBC needs mysql-connector-j on JMeter's lib path; this script copies the
# jar from the local Maven repository when JMETER_HOME is set.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JMETER="${JMETER:-jmeter}"
OUT="$ROOT/docs/measurements/perf"
mkdir -p "$OUT"
THREADS="${THREADS:-16}"
DURATION="${DURATION:-15}"

if [[ -n "${JMETER_HOME:-}" && -f "$HOME/.m2/repository/com/mysql/mysql-connector-j/8.3.0/mysql-connector-j-8.3.0.jar" ]]; then
  cp "$HOME/.m2/repository/com/mysql/mysql-connector-j/8.3.0/mysql-connector-j-8.3.0.jar" "$JMETER_HOME/lib/"
fi

curl -sf "http://127.0.0.1:8080/api/perf/hot/cache?id=1" >/dev/null
"$JMETER" -n -t "$ROOT/perf/hot-read.jmx" -Jthreads="$THREADS" -Jduration="$DURATION" -Jramp=1 \
  -Jlabel=hot-db -Jpath=/api/perf/hot/db -l "$OUT/hot-db.csv"
"$JMETER" -n -t "$ROOT/perf/hot-read.jmx" -Jthreads="$THREADS" -Jduration="$DURATION" -Jramp=1 \
  -Jlabel=hot-cache -Jpath=/api/perf/hot/cache -l "$OUT/hot-cache.csv"
"$JMETER" -n -t "$ROOT/perf/rate-limit.jmx" -Jthreads=32 -Jduration="$DURATION" -Jramp=1 \
  -l "$OUT/rate-limit.csv"

mysql --protocol=TCP -h127.0.0.1 -utrip -ptrip trip_bench \
  -e "ALTER TABLE external_event DROP INDEX idx_external_event_idempotency;"
"$JMETER" -n -t "$ROOT/perf/idempotency-lookup.jmx" -Jthreads="$THREADS" -Jduration="$DURATION" -Jramp=1 \
  -Jlabel=idempotency-no-index -l "$OUT/idempotency-no-index.csv"
mysql --protocol=TCP -h127.0.0.1 -utrip -ptrip trip_bench \
  -e "ALTER TABLE external_event ADD INDEX idx_external_event_idempotency (source, place_name, start_time, trip_id);"
"$JMETER" -n -t "$ROOT/perf/idempotency-lookup.jmx" -Jthreads="$THREADS" -Jduration="$DURATION" -Jramp=1 \
  -Jlabel=idempotency-index -l "$OUT/idempotency-index.csv"

python3 "$ROOT/perf/summarize.py" "$OUT/hot-db.csv" hot-db
python3 "$ROOT/perf/summarize.py" "$OUT/hot-cache.csv" hot-cache
python3 "$ROOT/perf/summarize.py" "$OUT/rate-limit.csv" assistant
python3 "$ROOT/perf/summarize.py" "$OUT/idempotency-no-index.csv" idempotency-no-index
python3 "$ROOT/perf/summarize.py" "$OUT/idempotency-index.csv" idempotency-index
