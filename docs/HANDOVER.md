# Handover: Listing Monitor

Status as of 2026-12-01, `main` at `af669ba`. A case-study prototype, not a production service. Read `CLAUDE.md` and
`.specify/memory/constitution.md` first; the constitution wins over everything else.

## 1. What this is
Kijiji-style marketplace feature: a buyer types a natural-language search ("used Toyota RAV4 under $15,000 with under
120,000 km near Toronto"), saves it, and gets an instant, explainable alert when a matching ad is posted.
Java 25, hexagonal architecture, Lucene BM25 plus a term-graph semantic ranker, CQRS with a transactional outbox.
Data is synthetic (1,500 seeded listings plus a simulator).

## 2. Run it
```bash
docker compose up -d --build     # app :8080, Grafana :3000, Prometheus :9090 (all bound to 127.0.0.1)
./scripts/smoke.sh               # quick end-to-end check
make verify                      # unit tests + hardened stack + container integration tests (same as CI)
make uat                         # pytest acceptance tests against the running stack (37 tests)
```
No local JDK needed: tests run in `maven:3-eclipse-temurin-25`. Compose defaults: `gcp` adapters (floci emulator for
Pub/Sub and Firestore) and Postgres for the catalog. `STREAM_ADAPTER=memory STORE_ADAPTER=memory QUEUE_ADAPTER=memory
CATALOG_ADAPTER=memory` runs everything in process.

## 3. How it works
```
POST listing ─▶ SqlCatalog (Postgres: listing + outbox, one txn) ─▶ outbox relay ─▶ Pub/Sub listing-events
                                                                                         │
                  Lucene index (read model) ◀── MatchService ◀──────────────────────────┘
                                                  │ match against saved queries (Firestore)
                                                  ├─▶ Notifier: SSE toast to the browser (fast path)
                                                  └─▶ AlertQueue (Pub/Sub alert-notifications, DLQ after 5 attempts)
                                                         ─▶ NotificationDispatcher (retry, idempotent) ─▶ Gateway (log stub)
```
- Package layout: `domain/` pure model and ranking, `port/` interfaces, `app/` use cases, `adapter/*` (lucene, memory, gcp,
  sql, http, parse, notify, sim, obs), `Main` is wiring only. An architecture test fails the build if core code imports adapters.
- Rankers V1 (keyword baseline), V2 (term-graph expansion), V3 (semantic coverage, recency, negation guard). A ranking
  change needs before/after eval evidence in the PR (ADR 0002).
- Saved-search parsing: rules on the search path; an LLM parser runs once per saved search in the background, chain
  Gemini, then Claude, then rules (`GEMINI_PRIMARY=false` reverses it). Validated, budgeted, falls back on any failure.
- Domain language and bounded contexts: `docs/ddd.md`. Decisions: `docs/adr/0001` to `0006`.

## 4. Configuration (environment variables)
| Variable | Default | Meaning |
| --- | --- | --- |
| `STREAM_ADAPTER`, `STORE_ADAPTER`, `QUEUE_ADAPTER` | `gcp` in compose | `gcp` (floci Pub/Sub, Firestore) or `memory` |
| `CATALOG_ADAPTER` | `sql` in compose | `sql` (Postgres) or `memory`; `JDBC_URL`, `JDBC_USER`, `JDBC_PASSWORD` |
| `PUBSUB_EMULATOR_HOST`, `FIRESTORE_EMULATOR_HOST`, `GCP_PROJECT` | floci:4588, demo-project | emulator endpoints |
| `PARSER` | `auto` | `rules`, `claude`, `gemini`, `auto` |
| `GEMINI_PRIMARY` | `true` | Gemini first, Claude failover; `false` flips |
| `GEMINI_API_KEY`, `ANTHROPIC_API_KEY` | from `.env` | put keys in a git-ignored `.env` (see `.env.example`) |
| `GEMINI_MODEL`, `CLAUDE_MODEL`, `PARSER_DAILY_BUDGET` | `gemini-3.8-flash`, `claude-haiku-5-5`, 1000 | model ids and daily call cap |
| `GATEWAY_MAX_ATTEMPTS`, `GATEWAY_BACKOFF_MS` | 3, 200 | retries and backoff inside the dispatcher |
| `GATEWAY_FAIL_RATE` | 0 | demo switch: simulate gateway outages (retry and dead-letter demo) |
| `SEED_LISTINGS`, `FEED_INTERVAL_SECONDS`, `PORT` | 1500, 3, 8080 | demo data and feed |

`docker-compose.yml` currently sets `ANTHROPIC_API_KEY: ""` inside the container, so Claude is off (deliberate, requested).
Restore `${ANTHROPIC_API_KEY:-}` to enable it.

## 5. Quality gates and delivery
- **CI** (`.github/workflows/ci.yml`, workflow `CI`): `build-and-test` (unit, architecture rule, golden-set ranking gate),
  `static-analysis` (SpotBugs and FindSecBugs), `stack-tests` (compose, integration script, pytest UAT, Trivy image scan),
  `iac-checks` (Terraform fmt, validate, Trivy config scan), `monitoring-rules` (`promtool`), and `CI gate`.
  Separate workflows: `Security - CodeQL`, `Security - Secret scan` (Gitleaks), `Lint - Workflows`, `AI review - Pull request`.
- **Branch protection must require `CI gate`.** The old job names (`unit`, `integration`, ...) no longer exist.
- **CD** (`cd.yml`) is manual and has never run. It requires green CI for the commit, deploys staging, smoke tests,
  waits for approval, canaries 10%, then promotes or rolls back. `scripts/canary-check.sh` is a placeholder.
- Tests: `MonitorTests`, `ClaudeParserTest`, `GeminiParserTest`, `NotificationTests` (JUnit); `uat/` (pytest, 37 tests).

## 6. Operations
Metrics at `/metrics`; four Grafana dashboards (Overview, Pipeline, Search and ranking, Runtime), generated by
`ops/grafana/gen_dashboards.py`. Prometheus rules in `ops/alerts.yml`:

| Alert | Fires when | First checks |
| --- | --- | --- |
| `OutboxBacklog` | `outbox_pending` above 100 for 1 min | Postgres reachable? relay thread logs `outbox relay error`; Pub/Sub emulator healthy? |
| `ProjectionLagHigh` | p95 `projection_lag_seconds` above 5 s for 2 min | match fan-out slow? `match_duration_seconds`, `listing_handle_duration_seconds`; index size |
| `NotificationDeadLetters` | `notifications_dead_total` increases | gateway failing: `notifications_failed_total`, `notifications_retried_total`; inspect `alert-notifications-dlq` |

Notification demo: `GATEWAY_FAIL_RATE=1 docker compose up -d --force-recreate app`, post a matching ad, watch
`notifications_failed_total`, then `notifications_dead_total` rise. Reset by recreating the app without the variable.
Rules are syntax-checked in CI; they have not been seen firing under real failure.

## 7. Known gaps and risks
1. **The `gcp` adapters work only against the floci emulator** (plaintext, no credentials). Cloud Run needs Application
   Default Credentials support first (task T27). Terraform and CD already assume `gcp` adapters, so a real deploy fails today.
2. Terraform is validated, never applied. The Pub/Sub service agent has no grants on the dead-letter topics, and Cloud
   Monitoring has no equivalent of the outbox and projection-lag rules.
3. No authentication: the user id is a query parameter (demo persona switch).
4. Single-instance index and an in-memory idempotency key set in the dispatcher; scale-out needs a durable key store and
   replica design (`specs/003-search-ha-and-media-cdn`).
5. Notification gateway is a log stub: no real email or push, no consent or throttling (T17).
6. `POST /api/saved` with an empty body is accepted (creates a search with no criteria).
7. Retries stack: 3 gateway attempts times up to 5 queue deliveries means up to 15 gateway calls per failing alert.
8. The Gemini HTTP timeout is 60 s; a slow call delays a saved-search enrichment (it is off the search path).
9. `AI review - Pull request` failed on earlier runs (cause not investigated; likely a missing `ANTHROPIC_API_KEY` secret).
10. Semantic ranking is a transparent term graph, not embeddings. English only. Evaluation numbers (F1 0.73, 0.88, 0.92)
    are on synthetic data and show the mechanism, not Kijiji performance.

## 8. Roadmap
Tracked in `specs/001-listing-monitor/tasks.md` (open: T15b, T15d, T16, T17, T18, T21, T27) and
`specs/003-search-ha-and-media-cdn/tasks.md` (cache, index high availability, media CDN, and the deferred Lucene Monitor
reverse-search migration, do its cache step F01 first and migrate only when a benchmark shows matching time growing with
query count).

## 9. Where things are
`CLAUDE.md` agent and team context · `docs/ddd.md` domain model · `docs/adr/` decisions · `docs/diagrams/` Excalidraw
(`architecture` as built, `architecture-target` from the original sketch, `delivery`) · `docs/interview-cheat-sheet.md` ·
`specs/` spec-kit features 001 to 003 · `infra/terraform/` GCP IaC · `ops/` Prometheus and Grafana · `uat/` acceptance
tests · `.claude/` shared settings and skills.
