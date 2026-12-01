# Runbook: projection lag high

**Alert**: `ProjectionLagHigh` (p95 of `projection_lag_seconds` above 5 s for 2 minutes). Severity: page.

## Symptom
Alerts and search results trail the catalog: the time from a listing being posted to it being indexed and matched is growing.
`projection_lag_seconds` measures posting time to the moment `MatchService` handles the event.

## Impact
Buyers get alerts late. The post-to-alert SLO is p95 under 60 s; the 5 s rule is an early warning.

## Diagnose
1. Is it the relay or the matcher? Check the outbox first: if `outbox_pending` is high, follow [outbox backlog](outbox-backlog.md).
2. Is matching slow? Compare these in Grafana (Pipeline and Search dashboards) or on `/metrics`: **(verified names)**
   `match_duration_seconds`, `listing_handle_duration_seconds`, `index_size`, `listings_ingested_total`, `match_errors_total`.
3. Many saved searches? Every listing is matched against all active saved queries, and `SavedQueries.active()` reads Firestore
   on each event. Count them: `curl -s "localhost:8080/api/saved?user=<id>"` per user, or watch `alerts_sent_total` growth.
4. Burst of traffic? `POST /api/simulate` and the feed simulator both add load; check `listings_submitted_total`.
5. CPU or memory pressure: `docker stats` for the `app` container (limits are set in `docker-compose.yml`).

## Fix
- Load from the simulator: lower `FEED_INTERVAL_SECONDS` pressure or set it to 0 and recreate the app.
- Too many saved searches (UAT runs leave their saved searches behind and they keep matching): restart the app to clear the
  in-memory set, or delete them through `DELETE /api/saved/{id}?user=...`.
- Sustained: this is the scaling limit of one instance. Follow-ups are in `specs/003-search-ha-and-media-cdn` (cache
  `active()` first, task F01; Lucene Monitor only after a benchmark).

## Verify
p95 `projection_lag_seconds` back under 5 s; a freshly posted ad alerts within seconds.

## Follow-up
Record what drove the lag and, if it was query count, the numbers: they decide the Lucene Monitor trigger (F02).
