# Listing Monitor

[![CI](https://github.com/joao-jordy/listing-monitor/actions/workflows/ci.yml/badge.svg)](https://github.com/joao-jordy/listing-monitor/actions/workflows/ci.yml)
[![CodeQL](https://github.com/joao-jordy/listing-monitor/actions/workflows/codeql.yml/badge.svg)](https://github.com/joao-jordy/listing-monitor/actions/workflows/codeql.yml)
[![Secret scan](https://github.com/joao-jordy/listing-monitor/actions/workflows/secrets.yml/badge.svg)](https://github.com/joao-jordy/listing-monitor/actions/workflows/secrets.yml)
[![Workflow lint](https://github.com/joao-jordy/listing-monitor/actions/workflows/workflow-lint.yml/badge.svg)](https://github.com/joao-jordy/listing-monitor/actions/workflows/workflow-lint.yml)

Case-study prototype of a Kijiji-style marketplace feature: a buyer types a natural-language search, saves it, and gets an
instant, explainable alert when a matching ad goes live. Hexagonal architecture, Java 25 virtual threads, Lucene BM25 plus a
term-graph semantic ranker, CQRS with a transactional outbox (Postgres), floci-gcp (Pub/Sub and Firestore), a durable alert
queue with a retrying, idempotent notification dispatcher, Prometheus alerts and Grafana, spec-kit, and GitHub Actions CI/CD.
Data is synthetic: the ranking numbers show the mechanism, not Kijiji performance.

**New here?** Start with [docs/ONBOARDING.md](docs/ONBOARDING.md). **Taking over?** Read [docs/HANDOVER.md](docs/HANDOVER.md)
and the [runbooks](docs/runbooks/README.md).

## Contents
[Quick start](#quick-start) · [Demo](#demo-5-minutes) · [Architecture](#architecture) · [Configuration](#configuration) ·
[Testing](#testing) · [CI/CD](#cicd) · [Observability](#observability-and-alarms) · [Documentation index](#documentation-index) ·
[Repository layout](#repository-layout) · [Known limits](#known-limits)

## Quick start
```bash
docker compose up -d --build        # needs Docker; builds with Java 25 inside
open http://localhost:8080          # app: browse, save search, post ad, compare rankers, eval
open http://localhost:3000          # Grafana, anonymous admin (Prometheus is on :9090)
./scripts/smoke.sh                  # end-to-end check
```
No local JDK is needed. `make verify` runs the same steps as CI; `make uat` runs the acceptance tests against the running stack.

## Demo (5 minutes)
1. Browse: type `used Toyota RAV4 under $15,000 with under 120,000 km near Toronto`. See parsed chips, results, "why matched".
2. Press **Save this search**. Open **Post ad**, publish the prefilled RAV4: a toast alert arrives in milliseconds.
3. Search `2 bedroom pet friendly apartment near Toronto under $2,800`, switch ranker V1 to V3 and watch recall rise.
4. **Compare rankers**: pick that golden query, V1 to V3: gained and lost hits, precision, recall, nDCG@10.
5. **Ranking eval**: run all golden queries; average F1 is V1 0.73, V2 0.88, V3 0.92 on the synthetic golden set.
6. Grafana: alert latency, alerts per minute, cache hit ratio, virtual-thread count.

## Architecture
Editable sources are Excalidraw files in [docs/diagrams/](docs/diagrams/) (open at <https://excalidraw.com>, File, Open, or with
the VS Code Excalidraw extension). The diagrams below are Mermaid renderings of the same designs, so they show on GitHub.

### As built: components and data flow
Source: [architecture.excalidraw](docs/diagrams/architecture.excalidraw). Writes go to Postgres; search and matching read from
a Lucene projection that is eventually consistent.

```mermaid
flowchart LR
  Buyer["Buyer (browser UI)"] -->|"search, save"| Web["HTTP API + SSE<br/>JDK HttpServer, virtual threads"]
  Seller["Seller / simulator"] -->|"post ad"| Web
  Web --> SQS["SavedQueryService<br/>+ QueryParser chain"]
  Web --> Search["SearchService<br/>TTL cache"]
  SQS -->|"parse once per saved search"| LLM["Gemini, then Claude, then rules<br/>validated, budgeted"]
  SQS -->|"save"| FS[("Firestore<br/>saved searches")]
  Search -->|"BM25 candidates"| Index[("Lucene in-memory index<br/>read model")]
  Web -->|"command: write"| Catalog[("Postgres catalog<br/>listing + outbox, one txn")]
  Catalog --> Relay["Outbox relay<br/>polling, at-least-once"]
  Relay --> PS["Pub/Sub listing-events"]
  PS -->|"event: project + match"| Match["MatchService<br/>fan-out per saved search"]
  Match --> Index
  Match -->|"read active queries"| FS
  Match -->|"alert + why matched"| SSE["SSE toast"]
  Match -->|"alert"| AQ["Pub/Sub alert-notifications<br/>dead-letter after 5 attempts"]
  AQ --> Disp["NotificationDispatcher<br/>retry, idempotent"]
  Disp --> GW["Gateway<br/>log stub today"]
  Web -.->|"metrics"| Obs["Micrometer, Prometheus, Grafana"]
  Match -.-> Obs
  Relay -.-> Obs
```

### Alert path in time
```mermaid
sequenceDiagram
  participant S as Seller
  participant API as App (HTTP)
  participant DB as Postgres
  participant R as Outbox relay
  participant PS as Pub/Sub
  participant M as MatchService
  participant Q as Alert queue
  participant D as Dispatcher
  participant G as Gateway
  S->>API: POST /api/listings
  API->>DB: insert listing + outbox row (one transaction)
  R->>DB: poll unpublished rows
  R->>PS: publish listing event
  PS->>M: deliver event
  M->>M: index listing, match saved queries
  M-->>API: SSE toast (fast path)
  M->>Q: publish alert
  Q->>D: deliver (at-least-once)
  D->>G: send, retry with backoff
  G-->>D: ok or failure
  Note over Q,D: failure: nack and redeliver, dead-letter after 5 attempts
```

### Hexagonal rule
`domain`, `port` and `app` import only the JDK. Adapters are wired in `Main` only; a test fails the build otherwise
([constitution](.specify/memory/constitution.md), [ADR 0001](docs/adr/0001-hexagonal-and-java25.md)).

```mermaid
flowchart LR
  subgraph Adapters
    HTTP["http"]
    LuceneA["lucene"]
    GCPA["gcp"]
    SQLA["sql"]
    MEM["memory"]
    PARSE["parse"]
    NOTIFY["notify"]
    OBS["obs"]
  end
  subgraph Core["Core: JDK only"]
    PORTS["port<br/>interfaces"]
    APP["app<br/>use cases"]
    DOM["domain<br/>model, ranking"]
  end
  Main["Main<br/>wiring only"] --> Adapters
  Adapters --> PORTS
  APP --> PORTS
  APP --> DOM
  PORTS --> DOM
```

### Target design (original sketch)
Source: [architecture-target.excalidraw](docs/diagrams/architecture-target.excalidraw), drawn from the hand-drawn sketch.
It adds an ingest function, an alarm function with a notify queue and a notification gateway, and a legacy app. What exists
today: the notify queue and dispatcher ([spec 002](specs/002-durable-notification-and-sync-alarm/spec.md), built) and a gateway
stub. Not built: separate Lambda-style ingest and alarm deployables, a real gateway, the legacy-app integration.

```mermaid
flowchart TD
  Topic["Topic"] --> Lambda{{"Lambda"}}
  Lambda --> Cat[("Ads catalog<br/>relational DB, write")]
  Cat --- Legacy["Legacy app"]
  Lucene["Apache Lucene<br/>in-memory search engine, read"] -->|"WAL"| Cat
  Lucene -. "observability and alarms:<br/>keep it in sync" .- Cat
  Client{{"Client"}} -->|"RAV4"| WebApp["Web app: search ads"]
  WebApp --> Lucene
  WebApp --> NoSQL[("NoSQL: Firebase<br/>saved query criteria per client")]
  Lucene --> Alarm{{"Ads alarm function"}}
  Alarm --> NoSQL
  Alarm --> Notify(["Notify SQS"])
  Notify --> Gateway["Notification gateway"]
```

### Delivery: CI/CD and GCP
Source: [delivery.excalidraw](docs/diagrams/delivery.excalidraw). CI runs on every push and pull request; CD is manual and has
never run yet ([ADR 0004](docs/adr/0004-ci-cd.md), [deploy runbook](docs/runbooks/deploy-and-rollback.md)).

```mermaid
flowchart LR
  Dev["Developer + agent<br/>spec-kit, make verify"] --> Repo["GitHub repo<br/>PR + push"]
  Repo --> CI
  subgraph CI["CI workflow"]
    B["build-and-test<br/>unit, architecture, ranking gate"]
    SA["static-analysis<br/>SpotBugs, FindSecBugs"]
    ST["stack-tests<br/>compose, UAT, Trivy image"]
    IAC["iac-checks<br/>Terraform, Trivy config"]
    MR["monitoring-rules<br/>promtool"]
    GATE["CI gate"]
    B --> ST
    B --> GATE
    SA --> GATE
    ST --> GATE
    IAC --> GATE
    MR --> GATE
  end
  Repo --> SEC["CodeQL, Gitleaks, workflow lint"]
  GATE -->|"manual run"| CD
  subgraph CD["CD workflow (never run)"]
    V["verify-ci"] --> STG["Cloud Run staging<br/>smoke test"]
    STG --> APR["Manual approval"]
    APR --> CAN["Production 10% canary"]
    CAN --> PROMO["Promote, or roll back"]
  end
```

## Configuration
Everything is an environment variable; secrets go in a git-ignored `.env` (see [.env.example](.env.example)).
The full table is in [docs/HANDOVER.md](docs/HANDOVER.md#4-configuration-environment-variables).

| Variable | Default in compose | Meaning |
| --- | --- | --- |
| `STREAM_ADAPTER`, `STORE_ADAPTER`, `QUEUE_ADAPTER` | `gcp` | `gcp` (floci Pub/Sub, Firestore) or `memory` |
| `CATALOG_ADAPTER` | `sql` | `sql` (Postgres) or `memory` |
| `PARSER`, `GEMINI_PRIMARY` | `auto`, `true` | parser choice; `true` means Gemini, then Claude, then rules |
| `GEMINI_API_KEY`, `ANTHROPIC_API_KEY` | from `.env` | LLM keys; without any key the rule parser runs |
| `GATEWAY_MAX_ATTEMPTS`, `GATEWAY_BACKOFF_MS`, `GATEWAY_FAIL_RATE` | 3, 200, 0 | dispatcher retries; fail rate simulates outages |

Compose currently blanks `ANTHROPIC_API_KEY` inside the container, so Claude is off until that line in
[docker-compose.yml](docker-compose.yml) is restored. The `gcp` adapters talk to the floci emulator only (task T27 covers real GCP).

## Testing
| Command | What it runs |
| --- | --- |
| `make test` | unit tests, architecture rule and ranking gate in a Java 25 container |
| `make up` / `make integration` / `make verify` | hardened stack, container integration script, and all three (same as CI) |
| `make uat` | 37 pytest acceptance tests in [uat/](uat/): the RAV4 and pet-friendly rental use cases, platform checks |
| `make lint-ci` | lint the GitHub workflows with actionlint |
| `./scripts/smoke.sh` | quick end-to-end check |

## CI/CD
Workflows in [.github/workflows/](.github/workflows/): [CI](.github/workflows/ci.yml) (require its `CI gate` check in branch
protection), [CD](.github/workflows/cd.yml) (manual), [CodeQL](.github/workflows/codeql.yml),
[Secret scan](.github/workflows/secrets.yml), [Workflow lint](.github/workflows/workflow-lint.yml),
[AI review](.github/workflows/claude-review.yml). Containers are hardened (distroless Java 25, nonroot, digest-pinned,
read-only root filesystem, capabilities dropped). Infrastructure as code for GCP is in [infra/terraform/](infra/terraform/README.md)
(validated, never applied).

## Observability and alarms
Four Grafana dashboards (Overview, Pipeline, Search and ranking, Runtime) live in
[ops/grafana/dashboards/](ops/grafana/dashboards/), generated by [ops/grafana/gen_dashboards.py](ops/grafana/gen_dashboards.py).
Prometheus alert rules are in [ops/alerts.yml](ops/alerts.yml), each linked to a runbook:

| Alert | Runbook |
| --- | --- |
| `OutboxBacklog` | [outbox-backlog](docs/runbooks/outbox-backlog.md) |
| `ProjectionLagHigh` | [projection-lag-high](docs/runbooks/projection-lag-high.md) |
| `NotificationDeadLetters` | [notification-dead-letters](docs/runbooks/notification-dead-letters.md) |

More runbooks: [app unhealthy](docs/runbooks/app-unhealthy.md), [LLM parser fallback](docs/runbooks/llm-parser-fallback.md),
[deploy and rollback](docs/runbooks/deploy-and-rollback.md).

## Documentation index
**Start here**
- [docs/ONBOARDING.md](docs/ONBOARDING.md): first run, mental model, daily loop, first-week tasks
- [docs/HANDOVER.md](docs/HANDOVER.md): current state, configuration, operations, known gaps
- [docs/runbooks/](docs/runbooks/README.md): one page per alert or failure mode
- [CLAUDE.md](CLAUDE.md): team and agent context; [constitution](.specify/memory/constitution.md) wins over everything

**Design**
- [docs/ddd.md](docs/ddd.md): domain, ubiquitous language, bounded contexts, TDD plan
- Decisions ([docs/adr/](docs/adr/)): [0001 hexagonal and Java 25](docs/adr/0001-hexagonal-and-java25.md) ·
  [0002 ranking evidence](docs/adr/0002-ranking-evidence.md) · [0003 observability](docs/adr/0003-observability.md) ·
  [0004 CI/CD](docs/adr/0004-ci-cd.md) · [0005 CQRS and outbox](docs/adr/0005-cqrs-outbox.md) ·
  [0006 durable notification](docs/adr/0006-durable-notification.md)
- Diagrams: [architecture](docs/diagrams/architecture.excalidraw) ·
  [architecture-target](docs/diagrams/architecture-target.excalidraw) · [delivery](docs/diagrams/delivery.excalidraw)

**Specs (spec-kit)**
- [001 listing monitor](specs/001-listing-monitor/spec.md): [plan](specs/001-listing-monitor/plan.md), [tasks](specs/001-listing-monitor/tasks.md) (core, built)
- [002 durable notification and sync alarm](specs/002-durable-notification-and-sync-alarm/spec.md): [plan](specs/002-durable-notification-and-sync-alarm/plan.md), [tasks](specs/002-durable-notification-and-sync-alarm/tasks.md) (built)
- [003 search HA and media CDN](specs/003-search-ha-and-media-cdn/spec.md): [plan](specs/003-search-ha-and-media-cdn/plan.md), [tasks](specs/003-search-ha-and-media-cdn/tasks.md) (design only, includes the deferred Lucene Monitor idea)

**Other**
- [docs/interview-cheat-sheet.md](docs/interview-cheat-sheet.md): the pitch, numbers and pushback answers
- [infra/terraform/README.md](infra/terraform/README.md): GCP infrastructure
- Team skills in [.claude/skills/](.claude/skills/): `sdlc-flow`, `hexagonal-change`, `ranking-change`, `observability-checklist`, and the `speckit-*` commands; shared permissions in [.claude/settings.json](.claude/settings.json)

## Repository layout
```
src/main/java/com/kijiji/monitor/
  domain/     pure model, ranking, term graph, text rules
  port/       interfaces (the boundaries)
  app/        use cases: SearchService, SavedQueryService, MatchService, EvalService, NotificationDispatcher
  adapter/    lucene, memory, gcp, sql, http, parse, notify, sim, obs
  Main.java   wiring only
src/test/     JUnit tests (parsers, ranking gate, architecture rule, notifications)
uat/          pytest acceptance tests against the running stack
ops/          Prometheus config and alert rules, Grafana dashboards and generator
infra/terraform/  GCP infrastructure as code
specs/  docs/  .specify/  .claude/  .github/  scripts/
```

## Known limits
Synthetic data and a single in-memory index instance; term-graph semantics, not embeddings; English only; no authentication
(the user id is a `?user=` query parameter); the notification gateway is a log stub; the `gcp` adapters work only against
the floci emulator; CD and Terraform have never run. The complete list, with severity and next steps, is in
[docs/HANDOVER.md](docs/HANDOVER.md#7-known-gaps-and-risks).
