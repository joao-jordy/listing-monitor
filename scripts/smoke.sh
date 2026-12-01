#!/usr/bin/env bash
# End-to-end smoke test against a running stack: save a search, post a matching ad, expect an alert fast.
# Usage: scripts/smoke.sh [base-url]   (CI runs it against docker compose; CD against the staging Cloud Run URL)
set -euo pipefail
BASE="${1:-http://localhost:8080}"
USER_ID="smoke-$RANDOM"

for i in $(seq 1 60); do curl -sf "$BASE/health" >/dev/null && break || sleep 2; done
HEALTH=$(curl -sf "$BASE/health"); [[ "$HEALTH" == *UP* ]] || { echo "health not UP: $HEALTH"; exit 1; }

curl -sf -X POST "$BASE/api/saved?user=$USER_ID" \
  -d '{"q":"used Toyota RAV4 under $15,000 with under 120,000 km near Toronto","ranker":"V3"}' >/dev/null
curl -sf -X POST "$BASE/api/listings" \
  -d '{"category":"AUTOS","title":"2017 Toyota RAV4 XLE","description":"One owner. 90,000 km.","price":14500,"km":90000,"city":"Toronto"}' >/dev/null
# negative control: over budget must NOT alert
curl -sf -X POST "$BASE/api/listings" \
  -d '{"category":"AUTOS","title":"2023 Toyota RAV4 Limited","description":"Like new. 12,000 km.","price":39000,"km":12000,"city":"Toronto"}' >/dev/null

for i in $(seq 1 20); do
  N=$(curl -sf "$BASE/api/alerts?user=$USER_ID" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)))')
  [ "$N" -ge 1 ] && break || sleep 1
done
ALERTS=$(curl -sf "$BASE/api/alerts?user=$USER_ID")
echo "$ALERTS" | python3 -c '
import sys, json
a = json.load(sys.stdin)
assert len(a) == 1, f"expected exactly 1 alert, got {len(a)}"
assert a[0]["listing"]["price"] == 14500, "wrong listing alerted"
assert a[0]["latencyMs"] < 60000, "latency SLO breached"
print("alert ok:", a[0]["listing"]["title"], a[0]["latencyMs"], "ms", a[0]["reasons"][:2])'

METRICS=$(curl -sf "$BASE/metrics")
grep -q '^alert_latency_seconds_count' <<<"$METRICS" || { echo "missing alert latency metric"; exit 1; }
echo "SMOKE PASSED"
