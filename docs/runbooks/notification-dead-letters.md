# Runbook: notification dead letters

**Alert**: `NotificationDeadLetters` (`notifications_dead_total` increased in 5 minutes). Severity: ticket.

## Symptom
Alerts were matched but could not be handed to the gateway. The dispatcher retried (`GATEWAY_MAX_ATTEMPTS`, default 3, with
backoff), the queue redelivered, and after 5 delivery attempts the message was dead-lettered.

## Impact
Users still see the in-app SSE toast and the alert in `GET /api/alerts` (the fast path does not use the queue). What they miss
is the channel delivery (email or push, once a real gateway exists). Today the gateway is a log stub.

## Diagnose
1. Confirm and size it: **(verified names)**
   ```bash
   curl -s localhost:8080/metrics | grep -E '^notifications_(published|delivered|failed|retried|dead|duplicate|publish_errors)_total'
   ```
   `failed` counts every failed gateway call, `retried` the in-dispatcher retries, `dead` messages that landed in the DLQ,
   `publish_errors` queue publishes that failed (matching continues).
2. Why is the gateway failing? Look at the cause logged by the dispatcher path and the gateway:
   `docker compose logs --tail 300 app | grep -i -E "gateway|notify user"`.
3. Is it a drill? `GATEWAY_FAIL_RATE` above 0 simulates outages: `docker compose exec app env | grep GATEWAY`.
4. Is Pub/Sub healthy? `docker compose ps floci`.

## Fix
- Simulated failure: recreate the app without `GATEWAY_FAIL_RATE` (`docker compose up -d --force-recreate app`).
- Real gateway outage: restore the provider, then new alerts flow again.
- Lower `GATEWAY_MAX_ATTEMPTS` if the provider bills or rate-limits per call: one failing alert can cost up to 15 calls
  (3 dispatcher attempts times up to 5 queue deliveries, ADR 0006).

## Recovery of the dead-lettered alerts
**There is no replay today.** The app reads the dead-letter topic only to count messages (`alert-dlq-monitor`) and
acknowledges them, so the payloads are not kept. The matched alerts remain visible through `GET /api/alerts?user=...`
(in memory, lost on restart). If channel delivery for those alerts matters, a replay path needs the DLQ subscription to retain
messages and a re-publish tool. Treat this as a gap, not a procedure.

## Verify
`notifications_dead_total` stops increasing, `notifications_delivered_total` grows with `notifications_published_total`.

## Follow-up
Drill it on purpose before relying on it: `GATEWAY_FAIL_RATE=1 docker compose up -d --force-recreate app`, post a matching ad,
and watch failed, then retried, then dead rise. Recreate the app without the variable afterwards.
