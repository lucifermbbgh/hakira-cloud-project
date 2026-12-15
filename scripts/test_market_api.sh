#!/usr/bin/env bash
set -euo pipefail

BASE="${BASE:-http://localhost:9000}"
PERIOD_START="${PERIOD_START:-2026-12-01}"
PERIOD_END="${PERIOD_END:-2026-12-31}"
CODE="${CODE:-600000}"

LOGIN=$(curl -sS -m 10 -X POST "$BASE/login" \
  -d 'username=admin&password=admin123')
TOKEN=$(printf '%s' "$LOGIN" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["token"])')

call() {
  local path="$1"
  local code
  code=$(curl -sS -m 15 -o /tmp/market-api-response -w '%{http_code}' \
    "$BASE$path" -H "Authorization: Bearer $TOKEN")
  printf '\n[%s] %s\n' "$code" "$path"
  cat /tmp/market-api-response
  printf '\n'
}

echo "== 当前账号 =="
printf '%s' "$LOGIN" | python3 -c 'import sys,json;d=json.load(sys.stdin);print(d.get("data",{}).get("username","admin"))'
call "/market/instruments?page=1&size=20"
call "/market/calendar?start=$PERIOD_START&end=$PERIOD_END"
call "/market/bars/daily?code=$CODE&start=$PERIOD_START&end=$PERIOD_END"
call "/market/bars/daily?code=$CODE&start=$PERIOD_START&end=$PERIOD_END&adjust=hfq"
call "/market/bars/daily?code=$CODE&start=$PERIOD_START&end=$PERIOD_END&adjust=qfq"
call "/market/bars/minute?code=$CODE&interval=5"
call "/market/index/bars?code=000300&start=$PERIOD_START&end=$PERIOD_END"
call "/market/jobs?page=1&size=20"
call "/market/datasets?dataType=DAILY"
