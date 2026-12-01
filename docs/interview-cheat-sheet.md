# Interview cheat sheet (one page)

## One-line pitch
Help buyers hear about the right listing before someone else does: instant, explainable alerts from natural-language saved searches. Prove it with a holdout before scaling.

## Demo order (15 min)
1. Search `used Toyota RAV4 under $15,000 with under 120,000 km near Toronto`: chips + "why matched".
2. Save it, Post ad (prefilled RAV4): live alert.
3. Compare `2 bedroom pet friendly apartment near Toronto under $2,800`, V1 to V3.
4. Eval tab: F1 0.73 / 0.88 / 0.92.
5. Grafana: alert latency, projection lag, outbox backlog.
Start: `docker compose up -d --build` (app :8080, Grafana :3000). Backup if it breaks: `make verify`, or the doc's results table.

## Numbers (synthetic data, 1,500 listings, 5 golden queries)
| | V1 baseline | V2 + term graph | V3 + semantic, coverage, negation |
| --- | --- | --- | --- |
| Avg F1 | 0.73 | 0.88 | 0.92 |
| Avg nDCG@10 | 0.97 | 1.00 | 1.00 |
| Pet-friendly query: recall | 0.17 (8 of 47) | 1.00 | 1.00 |
| Pet-friendly query: precision | 1.00 | 0.59 | 0.84 |
| Family SUV recall | 0.21 | 0.50 | 0.50 |
Alert latency locally: about 20 to 300 ms, one instance. Say: shows the mechanism, not Kijiji performance.

## Metrics to quote
- North star: seller chats started from alerts per weekly active alert user.
- Guardrails: dismiss and mute rate, notifications per user per day, LLM cost per active user.
- Experiment: user-level randomization, 10% holdout, at least 4 weeks, ship/iterate/stop rules agreed in week 0.
- SLO: p95 post-to-alert under 60 s (assumed target).

## Architecture in 20 seconds
Hexagonal (ports and adapters), Java 25 virtual threads. CQRS: Postgres write side + transactional outbox, Pub/Sub, Lucene read model, Firestore saved searches. Eventual consistency, idempotent projections. Alerts go through a durable queue to an idempotent, retrying dispatcher and a gateway stub. AWS equivalent: RDS, SNS/SQS, OpenSearch, DynamoDB.

## Pushback answers
- **Why not a read replica?** Scales the same relational shape; cannot do BM25, term expansion, or fan-out of one listing to many standing queries.
- **Why not an LLM per listing?** Cost, latency, injection risk from listing text. LLM only at low-volume points (parse once per saved search, judge borderline), cached, schema-validated, with a fallback.
- **Is 0.92 real?** No, synthetic. First real step: a labeled sample from production.
- **Single instance?** Yes. Next: Lucene Monitor or a sharded query index; CDC instead of the polling outbox.
- **Where do agents help, where do humans decide?** Agents: scaffolding, adapters, tests, upgrades. Humans: specs, ranking changes, notification copy. CI gates (architecture rule, ranking gate) catch regressions.
- **Why DDD?** Core is matching and relevance; the catalog is upstream. Invariants (one alert per search and listing, negation never matches) become the first TDD tests.
- **Is the pipeline proven?** Yes for CI: green on GitHub (unit, SpotBugs, Terraform checks, compose integration + pytest UAT + image scan, Gitleaks, workflow lint). It caught real issues (CVEs in jackson/guava/postgresql, racy counters). CodeQL runs (the repository is public). The Cloud Run deploy workflow has not run.

## Also say
- Pytest acceptance tests (UAT) cover the RAV4 use case end to end; CI runs them. They found a cold-start slowness (first eval after restart over 15 s), now warmed at startup.
- 4 Grafana dashboards (overview with SLO, CQRS pipeline, search and ranking, runtime).

## Be upfront about
Synthetic data. Term-graph semantics, not embeddings. Claude and Gemini parsers are built (shared validation, daily budget, failover chain Gemini then Claude then rules by default; `GEMINI_PRIMARY=false` flips it), tested against fake APIs; Gemini also run live (agreed with the rules on the RAV4 query, but each call takes 4 to 35 s, so the LLM runs once per saved search in the background, never on the search path). Claude not run live yet and currently blanked in the compose container. Enable with ANTHROPIC_API_KEY or GEMINI_API_KEY (PARSER=rules|claude|gemini|auto); without a key the rule parser runs. Gemini model id gemini-3.8-flash verified live. No OpenTelemetry traces yet. The notification queue, retries and dedupe are built, but the gateway is a log stub: no real email or push. The `gcp` adapters talk to the floci emulator only. Cloud Run deploy never run.

## Questions to ask them (top 4)
1. How do new listings reach us: stream or polling? 2. What volume? 3. Which outcome matters most: engagement, seller liquidity, loyalty? 4. What production data can the agent use?
(Full list of 12 is in the doc.)

## If asked "what next?"
Live test of Claude vs Gemini vs rules parsers on the golden queries, borderline judge, OpenTelemetry traces, holdout harness, labeled production sample, then split packages by bounded context.
