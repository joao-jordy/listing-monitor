# Onboarding: Listing Monitor

For a new engineer (or coding agent) joining the project. Goal: running the system in 15 minutes, understanding it in a
day, and shipping a first small change in a week. For the current state and open risks, see `docs/HANDOVER.md`.

## Day 0: get it running (15 minutes)
You need Docker. Nothing else (Java 25 runs inside containers).
```bash
git clone https://github.com/joao-jordy/listing-monitor && cd listing-monitor
docker compose up -d --build     # first build takes a few minutes
open http://localhost:8080       # the app; Grafana is :3000, Prometheus :9090
./scripts/smoke.sh               # should end green
```
Then walk the product once (this is the demo, 5 minutes):
1. Search `used Toyota RAV4 under $15,000 with under 120,000 km near Toronto`. Note the parsed filter chips and each result's "why matched".
2. **Save this search**, open **Post ad**, publish the prefilled RAV4. An alert toast appears in milliseconds.
3. Search `2 bedroom pet friendly apartment near Toronto under $2,800`, switch the ranker V1 to V3, and watch recall rise.
4. **Compare rankers** and **Ranking eval** show the evidence behind V3.
5. Open Grafana: alert latency, projection lag, outbox backlog.

Optional LLM parsing: copy `.env.example` to `.env` and add `GEMINI_API_KEY` (and/or `ANTHROPIC_API_KEY`). Without keys the
rule parser runs and everything still works.

## Day 1: the mental model
The product is one pipeline, read it left to right:

```
seller posts ad ─▶ Postgres (listing + outbox, one transaction) ─▶ outbox relay ─▶ Pub/Sub
        ─▶ MatchService: index the listing (Lucene), match it against every saved search (Firestore)
        ─▶ alert: SSE toast now, and a durable queue ─▶ NotificationDispatcher ─▶ Gateway (log stub)
```
Three ideas explain most of the code:
- **Hexagonal.** `domain/`, `port/`, `app/` know only the JDK. Everything else (Lucene, Jackson, Micrometer, GCP,
  Postgres, HTTP) is an adapter wired in `Main`. A test fails the build if core code imports an adapter.
- **CQRS.** Writes go to Postgres; search and matching read from a Lucene projection that is eventually consistent. Lag is
  a first-class metric (`projection_lag_seconds`, `outbox_pending`).
- **Ranking is evidence-gated.** Rankers V1 (keyword baseline), V2 (term-graph expansion), V3 (semantic coverage, recency,
  negation guard) are versioned, and a golden set decides whether a change ships.

Read in this order (about two hours): `CLAUDE.md`, `.specify/memory/constitution.md`, `docs/ddd.md` (vocabulary and
contexts), `docs/adr/` (six short ADRs), then the code:

| Start here | Why |
| --- | --- |
| `Main.java` | the whole wiring in one file: which adapter plugs into which port |
| `port/Ports.java` | every boundary of the system |
| `app/MatchService.java` | the heart: index, prefilter, match, alert |
| `domain/Ranking.java`, `domain/Text.java` | scoring, term expansion, negation guard |
| `app/NotificationDispatcher.java` | retries and duplicate control on delivery |
| `adapter/sql/SqlCatalog.java` | transactional outbox and relay |
| `adapter/http/WebServer.java` | the HTTP API surface (JDK `HttpServer`, no framework) |

Vocabulary you will hear: listing, saved search, alert (unique per saved search and listing), ranker, golden set,
projection, term graph, negation guard. Definitions are in `docs/ddd.md` section 2; use these words in code, tests and tickets.

## Day 2: the loop you will use every day
```bash
make test         # unit, architecture rule and ranking gate in a Java 25 container
make up           # build the hardened image and start the stack
make uat          # pytest acceptance tests against the running stack (37 tests)
make verify       # test + up + integration scripts: identical to CI
make lint-ci      # lint GitHub workflows before pushing
```
When something breaks, `docs/runbooks/` has a page per alert and failure mode. Debug locally: `docker compose logs -f app`, `curl localhost:8080/metrics`, `curl localhost:8080/health`.
Run fully in process (no Pub/Sub, Firestore or Postgres): `STREAM_ADAPTER=memory STORE_ADAPTER=memory QUEUE_ADAPTER=memory CATALOG_ADAPTER=memory docker compose up -d --build`.

## How we work (the rules that bite)
These come from the constitution; reviewers block on violations.
1. **Spec first.** New behavior needs `specs/NNN-name/spec.md` and `tasks.md` before code (`/speckit-specify`, `/speckit-plan`, `/speckit-tasks`, `/speckit-implement` if you use Claude Code).
2. **Test first.** Start with a failing test. A bug fix starts with a test that reproduces it.
3. **Ranking changes need before/after numbers** from the eval in the PR description. The CI gate: V3 nDCG@10 and F1 not below V1.
4. **Every new flow emits Telemetry** and shows on a Grafana dashboard; every alert carries its "why matched".
5. **LLM calls stay off the hot path**: low volume only, cached, budget-capped, schema-validated, with a rules fallback. Listing text is untrusted input.
6. **Small and reversible.** Trunk-based, short branches, one task per commit, stdlib before a new dependency (justify any new one in the PR), never commit secrets (`.env` is git-ignored; Gitleaks runs in CI and pre-commit).

How a change moves: spec, plan, tasks, build, `make verify`, PR (what, why, spec link, ranking numbers if relevant),
CI, merge. CI must be green: the one required check is **`CI gate`**. Deploys are manual today (`cd.yml`, never run yet).
Full flow: `.claude/skills/sdlc-flow/SKILL.md`. Skills for common changes: `hexagonal-change` (add a port or adapter),
`ranking-change`, `observability-checklist`.

## Your first week: good starter tasks
Each is small, has a clear test, and teaches one part of the system.
1. **Reject an empty saved search.** `POST /api/saved` with `{}` is accepted today. Write the failing UAT first (expect HTTP 400), then fix it. Touches `WebServer`, `SavedQueryService`, `uat/`.
2. **Add a negation phrase** to `Text.DENIALS` or `Text.NEGATORS` with a unit test in `MonitorTests`, and show the eval before and after. Teaches the ranking gate.
3. **Cache `SavedQueries.active()` in process** (task F01 in `specs/003-search-ha-and-media-cdn/tasks.md`). Removes a Firestore read per listing event. Teaches ports, telemetry and why it matters for scale.
4. **Wire a real notification channel** behind the `Gateway` port (task T17). Start with a webhook adapter in `adapter/notify`. Teaches the dispatcher's retry and idempotency contract.
5. **Real GCP credentials** for the Pub/Sub and Firestore adapters (task T27). Larger; needs a GCP project.

## Where things are
`docs/diagrams/` Excalidraw (open at excalidraw.com): `architecture` is what is built, `architecture-target` is the
original design sketch, `delivery` is CI/CD and GCP · `specs/` features 001 to 003 · `infra/terraform/` GCP IaC (never
applied) · `ops/` Prometheus rules and Grafana dashboards (generated by `ops/grafana/gen_dashboards.py`) · `uat/` acceptance
tests · `.github/workflows/` CI, security scans and CD · `docs/interview-cheat-sheet.md` the pitch and talking points.

## Known sharp edges (so you do not lose an hour)
- The `gcp` adapters only talk to the floci emulator; they are not ready for real GCP yet.
- Compose blanks `ANTHROPIC_API_KEY` inside the container on purpose, so Claude parsing is off until that line is restored.
- The notification gateway is a log stub: you will see `notify user=...` lines, not real emails.
- The demo has no login: the user id is a `?user=` query parameter.
- Seed data is synthetic, so ranking numbers show the mechanism, not Kijiji performance.

## Getting unstuck
Search `docs/adr/` and `docs/ddd.md` before asking why something is the way it is. If the spec is silent on a behavior,
stop and ask instead of guessing (`/speckit-clarify`). Open questions for the team are listed in `docs/ddd.md` section 6.
