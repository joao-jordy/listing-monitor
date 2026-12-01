# Listing Monitor: team context for humans and coding agents

Kijiji-style listing alert engine. Read `.specify/memory/constitution.md` first; it wins over this file.

## Run
- `docker compose up -d --build` then open http://localhost:8080 (app), :3000 (Grafana), :9090 (Prometheus). Adapters: floci Pub/Sub + Firestore.
- `STREAM_ADAPTER=memory STORE_ADAPTER=memory QUEUE_ADAPTER=memory CATALOG_ADAPTER=memory docker compose up -d --build` for the in-process adapters.
- Tests in Java 25 without a local JDK: `docker run --rm -v "$PWD":/src -v maven-cache:/root/.m2 -w /src maven:3-eclipse-temurin-25 mvn -B verify`
- `make verify` = unit tests + hardened stack + container integration tests (same as CI). `./scripts/smoke.sh` is the quick end-to-end check.

## Domain language and contexts
Read `docs/ddd.md` before naming things or adding a feature: subdomains, ubiquitous language, bounded contexts, aggregates, invariants, and the TDD starting tests per context.

## Layout
CQRS: writes go to Postgres (`SqlCatalog`, transactional outbox), events flow through Pub/Sub, the Lucene index and alerts are eventually consistent projections.
`domain/` pure model and ranking · `port/` interfaces · `app/` use cases (incl. `NotificationDispatcher`) · `adapter/*` lucene, memory, gcp, sql, http, parse, notify, sim, obs · `Main` wiring only.
Alert path: `MatchService` → `Notifier` (SSE) and `AlertQueue` (Pub/Sub) → `NotificationDispatcher` (retry, idempotent) → `Gateway` (log stub). Alarms: `ops/alerts.yml`.

Diagrams: `docs/diagrams/*.excalidraw`. Infrastructure as code: `infra/terraform` (GCP: Cloud Run, Cloud SQL, Pub/Sub, Firestore, Secret Manager, WIF); run `terraform fmt` and `validate` before committing.

## Rules agents must follow
- Hexagonal: never import `adapter.*`, Lucene, Jackson, Micrometer or GCP types from `domain`, `port`, `app`.
- Spec first: new behavior needs `specs/<NNN>-*/spec.md` and `tasks.md`. Use `/speckit-specify`, `/speckit-plan`, `/speckit-tasks`, `/speckit-implement`.
- Ranking changes: run the eval, paste before/after in the PR (see skill `ranking-change`).
- New flows emit Telemetry and show on the dashboard (skill `observability-checklist`).
- Commits small; PR template from the `sdlc-flow` skill. Never commit secrets; `ANTHROPIC_API_KEY` comes from env.

## Skills in this repo (`.claude/skills`)
`sdlc-flow` how work moves from idea to production · `hexagonal-change` adding a port or adapter · `ranking-change` safe ranking work · `observability-checklist` · plus the spec-kit skills (`speckit-*`).

## Known limits
No authentication in the prototype: the user id is a query parameter (demo persona switch). Production reads it from the platform session. Compose ports bind to 127.0.0.1; Postgres credentials are demo values.
Single-instance index; semantic score is concept coverage over a term graph (no embeddings); negation guard is rule-based; English only.
