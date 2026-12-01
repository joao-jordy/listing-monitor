# Listing Monitor (case study prototype)

Kijiji-style marketplace with saved searches and instant, explainable alerts. Hexagonal architecture, Java 25 virtual threads,
Lucene BM25 + term-graph semantic ranking, in-memory caches, floci-gcp (Pub/Sub + Firestore), Prometheus + Grafana, spec-kit,
GitHub Actions CI/CD.

## Run

```bash
docker compose up -d --build        # needs Docker; builds with Java 25 inside
open http://localhost:8080          # app: browse, save search, post ad, compare rankers, eval
open http://localhost:3000          # Grafana dashboard "Listing Monitor" (anonymous admin)
./scripts/smoke.sh                  # end-to-end check
```

Demo script (5 minutes)
1. Browse: type `used Toyota RAV4 under $15,000 with under 120,000 km near Toronto`. See parsed chips, results, "why matched".
2. Press **Save this search**. Open **Post ad**, publish the prefilled RAV4: toast alert arrives in milliseconds.
3. Search `2 bedroom pet friendly apartment near Toronto under $2,800`, switch ranker V1 → V3 and watch recall rise.
4. **Compare rankers**: pick that golden query, V1 → V3: gained and lost hits, precision, recall, nDCG@10.
5. **Ranking eval**: run all golden queries; F1 V1 0.73, V2 0.88, V3 0.92.
6. Grafana: alert latency, alerts per minute, cache hit ratio, virtual-thread count.

LLM parser (optional): `ANTHROPIC_API_KEY` or `GEMINI_API_KEY`, `PARSER=rules|claude|gemini|auto`, `CLAUDE_MODEL`, `GEMINI_MODEL`, `PARSER_DAILY_BUDGET`. With both keys, Claude is primary, Gemini is automatic failover, rules are the last resort. Without a key the rule parser runs.

Adapters: `STREAM_ADAPTER` and `STORE_ADAPTER` = `gcp` (floci Pub/Sub, Firestore; default in compose) or `memory`.

## Tests (Java 25 container, no local JDK)
```bash
docker run --rm -v "$PWD":/src -v maven-cache:/root/.m2 -w /src maven:3-eclipse-temurin-25 mvn -B verify
```

## Diagrams and infrastructure
- `docs/diagrams/architecture.excalidraw`: hexagonal core + CQRS flow. `docs/diagrams/delivery.excalidraw`: CI/CD and GCP. Open them at https://excalidraw.com (File, Open) or with the VS Code Excalidraw extension.
- `infra/terraform/`: GCP infrastructure as code (see its README).

## Map
`CLAUDE.md` team context · `.specify/` constitution and spec-kit · `specs/001-listing-monitor` spec, plan, tasks · `.claude/skills` team skills ·
`docs/adr` decisions · `.github/workflows` CI/CD · `ops/` Prometheus and Grafana.
