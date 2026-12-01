# Runbook: app unhealthy or restarting

**Trigger**: `/health` not UP, the `app` container restarting, searches or posts failing, Grafana empty.

## Impact
Everything user-facing is down. Postgres holds the catalog and survives an app restart; the Lucene index, the alerts list and
the dispatcher claim set are in memory and are rebuilt or lost (see Fix).

## Diagnose
1. State of the stack: `docker compose ps` **(verified)**. Healthy services show `(healthy)`.
2. Health directly: `curl -s localhost:8080/health` returns `{"status":"UP","listings":N}` **(verified)**.
3. Why it is failing: `docker compose logs --tail 200 app`. Startup prints `adapters:`, `catalog=` and `query parser:` lines;
   a stack trace right after them names the failing adapter.
4. Dependencies: `docker compose ps postgres floci` (the app waits for both to be healthy). Postgres:
   `docker compose exec -T postgres pg_isready -U app -d catalog`.
5. Resource limits: `docker stats --no-stream`. The container is hardened (read-only root filesystem, dropped capabilities,
   memory and pid limits in `docker-compose.yml`), so an out-of-memory kill shows as repeated restarts.

## Fix
- Dependency down: start it (`docker compose up -d postgres floci`), then `docker compose up -d app`.
- Bad configuration (for example a typo in an adapter name or a missing `JDBC_URL`): fix the environment and recreate:
  `docker compose up -d --force-recreate app`.
- Stuck or unknown state: `docker compose restart app`. The integration test restarts the app on purpose and expects saved
  searches to survive (they live in Firestore).
- Full reset (local only, destroys data): `docker compose down -v && docker compose up -d --build --wait`.

## What an app restart does and does not recover
- **Recovered**: saved searches (Firestore), the catalog and outbox (Postgres). Unpublished outbox rows are published after
  the restart.
- **Rebuilt from seed only**: the Lucene index is re-seeded from the sample generator. Listings posted since the last start
  are in Postgres but **no code replays the catalog into the index**, so they are missing from search after a restart.
- **Lost**: the in-memory alerts list (`GET /api/alerts`) and the dispatcher's delivered-key set, so a redelivered alert after a
  restart could be sent again.

## Verify
`/health` UP with a populated index, `./scripts/smoke.sh` ends green, `docker compose ps` shows everything healthy.

## Follow-up
Index replay from the catalog is the missing piece for a real production restart story; it is part of the HA work in
`specs/003-search-ha-and-media-cdn` (index bootstrap and readiness gate, task H03).
