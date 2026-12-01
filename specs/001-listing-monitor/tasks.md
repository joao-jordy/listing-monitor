# Tasks: Listing Monitor

Phase 1, walking skeleton
- [x] T01 Domain model, geo, tokenizer
- [x] T02 Ports (index, saved queries, alerts, notifier, parser, stream, telemetry)
- [x] T03 Lucene index adapter with filters and BM25
- [x] T04 Rule-based query parser (LLM parser behind same port)
- [x] T05 Match service with virtual-thread fan-out and dedupe
- [x] T06 Sample data generator + feed simulator
- [x] T07 HTTP API + SSE + Kijiji-style UI

Phase 2, smart ranking
- [x] T08 Term graph (seeds, corpus, query log)
- [x] T09 Rankers V1/V2/V3, negation guard, coverage gate
- [x] T10 Golden set, metrics, compare API and UI

Phase 3, platform
- [x] T11 Observability: Micrometer, Prometheus, Grafana dashboard
- [x] T12 floci-gcp: Pub/Sub stream and Firestore saved queries
- [x] T13 CI/CD pipeline
- [x] T14 Team context: CLAUDE.md, skills, constitution
- [x] T19 CQRS: Postgres catalog + transactional outbox + relay, projection lag metric
- [x] T20 DDD: subdomains, language, bounded contexts (docs/ddd.md)
- [ ] T21 TDD backlog per context from docs/ddd.md section 5; then package-by-context split
- [x] T15a ClaudeQueryParser adapter (ANTHROPIC_API_KEY, forced tool schema, validation, fallback, daily budget); tested against a fake API, not yet against the live API
- [x] T15c GeminiQueryParser adapter (structured output); shared LlmQueryParser base; PARSER=rules|claude|gemini|auto; fake-API tests, not yet live
- [x] T15e LLM parse moved off the search path: rules on search, LLM enrichment once per saved search in the background (live Gemini: 4 to 35 s per call)
- [x] T23 pytest UAT suite for the RAV4 use case (uat/), runs in CI
- [x] T24 Grafana dashboards: overview, pipeline, search and ranking, runtime (ops/grafana/gen_dashboards.py)
- [ ] T15d Compare parsers on the golden queries (accuracy, latency, cost); needs Claude key in .env
- [ ] T15b LLM judge for borderline scores
- [x] T22 Static analysis: SpotBugs+FindSecBugs (CI), Gitleaks (CI + pre-commit), CodeQL (runs: the repository is public)
- [ ] T16 OpenTelemetry traces across ingest, match, notify
- [ ] T17 Real channels (push, email) with consent flow
- [ ] T18 Online experiment harness: holdout assignment and click feedback loop
- [x] T25 Gemini is the default primary parser (GEMINI_PRIMARY flag), chain Gemini > Claude > rules
- [x] T26 Durable alert queue, dispatcher with retry and dedupe, sync alarms (specs/002)
- [ ] T27 Real GCP clients: use Application Default Credentials when no emulator host is set (Pub/Sub, Firestore); today the `gcp` adapters work against floci only
