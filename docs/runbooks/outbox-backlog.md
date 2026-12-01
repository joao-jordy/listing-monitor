# Runbook: outbox backlog

**Alert**: `OutboxBacklog` (`outbox_pending` above 100 for 1 minute). Severity: page.

## Symptom
Listings are written to Postgres but their events are not reaching Pub/Sub. New ads are missing from search and alerts.

## Impact
The read side (Lucene index, matching, alerts) stops receiving new listings. Existing data and searches still work. Nothing
is lost: the listing row and its outbox event are written in one transaction, and the relay retries.

## Diagnose
1. How big is the backlog and is it moving? **(verified)**
   ```bash
   docker compose exec -T postgres psql -U app -d catalog -c "select count(*) filter (where published_at is null) as pending, count(*) as total from outbox"
   curl -s localhost:8080/metrics | grep '^outbox_pending'
   ```
2. Is the relay failing? It logs `outbox relay error:` and sleeps 1 s between tries. **(verified message text)**
   ```bash
   docker compose logs --tail 200 app | grep "outbox relay error"
   ```
3. Is Postgres up (`docker compose ps postgres`) and is the Pub/Sub emulator healthy (`docker compose ps floci`)?
4. Is the app running at all? See [app unhealthy](app-unhealthy.md).

## Fix
- Postgres down or unreachable: restart it (`docker compose up -d postgres`), the relay recovers by itself.
- Pub/Sub down: `docker compose up -d floci`, then restart the app if the publisher stays broken (`docker compose restart app`).
- Relay thread dead (no error lines, backlog frozen, app up): restart the app. The relay uses `FOR UPDATE SKIP LOCKED`, so
  restarting is safe and several instances would not double-publish.

## Verify
`outbox_pending` returns to 0 and `published_at` is filled for new rows. Post a test ad and confirm it appears in search.

## Follow-up
Delivery is at-least-once, so a restart may republish events; the projection is idempotent (index upsert by id, one alert per
saved search and listing). If backlog recurs under load, the upgrade path is CDC instead of the polling relay (ADR 0005).
