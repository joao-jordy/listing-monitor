#!/usr/bin/env bash
# Integration tests against the real container stack (app + Postgres + floci Pub/Sub/Firestore).
# Same script locally and in GitHub Actions. Assumes `docker compose up -d --wait` already ran.
set -euo pipefail
BASE="${BASE:-http://localhost:8080}"
U="it-$RANDOM"
fail() { echo "FAIL: $*"; exit 1; }
json() { python3 -c "import sys,json;d=json.load(sys.stdin);print($1)"; }

echo "1/5 end-to-end smoke (catalog -> outbox -> Pub/Sub -> projection -> alert)"
./scripts/smoke.sh "$BASE" >/dev/null

echo "2/5 CQRS: write side durable, outbox drained"
PENDING=$(docker compose exec -T postgres psql -U app -d catalog -tAc "select count(*) from outbox where published_at is null")
for i in $(seq 1 20); do [ "$PENDING" = "0" ] && break; sleep 1; PENDING=$(docker compose exec -T postgres psql -U app -d catalog -tAc "select count(*) from outbox where published_at is null"); done
[ "$PENDING" = "0" ] || fail "outbox backlog $PENDING"

echo "3/5 negation guard: 'no pets' must not alert a pet-friendly search"
curl -sf -X POST "$BASE/api/saved?user=$U" -d '{"q":"2 bedroom pet friendly apartment near Toronto under $2,800","ranker":"V3"}' >/dev/null
curl -sf -X POST "$BASE/api/listings" -d '{"category":"RENTALS","title":"2 bedroom condo for rent in Toronto","description":"No pets allowed. Near subway.","price":2400,"city":"Toronto","attrs":{"bedrooms":"2","pets":"no"}}' >/dev/null
curl -sf -X POST "$BASE/api/listings" -d '{"category":"RENTALS","title":"2 bedroom condo for rent in Toronto","description":"Cats and small dogs welcome. Near subway.","price":2500,"city":"Toronto","attrs":{"bedrooms":"2","pets":"yes"}}' >/dev/null
for i in $(seq 1 20); do N=$(curl -sf "$BASE/api/alerts?user=$U" | json 'len(d)'); [ "$N" -ge 1 ] && break; sleep 1; done
sleep 2
COUNT=$(curl -sf "$BASE/api/alerts?user=$U" | json 'len(d)'); [ "$COUNT" = "1" ] || fail "expected exactly one alert (the pet-welcoming ad), got $COUNT"

echo "4/5 ranking API and metrics"
OK=$(curl -sf "$BASE/api/eval" | json 'sum(m["ndcgAt10"] for m in d["metrics"] if m["ranker"]=="V3") >= sum(m["ndcgAt10"] for m in d["metrics"] if m["ranker"]=="V1")'); [ "$OK" = "True" ] || fail "V3 below V1"
METRICS=$(curl -sf "$BASE/metrics")
for m in alert_latency_seconds_count projection_lag_seconds_count outbox_pending alerts_sent_total; do
  grep -q "^$m" <<<"$METRICS" || fail "metric $m missing"
done
echo "5/5 persistence: saved searches survive an app restart (Firestore)"
docker compose restart app >/dev/null
for i in $(seq 1 60); do curl -sf "$BASE/health" >/dev/null && break || sleep 2; done
COUNT=$(curl -sf "$BASE/api/saved?user=$U" | json 'len(d)'); [ "$COUNT" = "1" ] || fail "saved search lost after restart (got $COUNT)"

echo "INTEGRATION PASSED"
