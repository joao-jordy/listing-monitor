# Implementation Plan: Listing Monitor

## Architecture (hexagonal)

```
 inbound adapters            application core                    outbound adapters
 ───────────────        ───────────────────────────────        ──────────────────────
 HTTP + SSE (JDK)  ──▶  SearchService / SavedQueryService  ──▶ LuceneListingIndex   (ListingIndex)
 Feed simulator    ──▶  MatchService (virtual-thread        ──▶ Firestore / Memory   (SavedQueries)
 Pub/Sub subscriber     fan-out per saved query)            ──▶ Pub/Sub / Memory     (ListingStream)
                        EvalService (golden + compare)      ──▶ SSE notifier         (Notifier)
                                                            ──▶ Pub/Sub / Memory     (AlertQueue) ─▶ NotificationDispatcher ─▶ Gateway
                        domain: Ranking, TermGraph, Text    ──▶ Rule / Claude / Gemini parser (QueryParser)
                                                            ──▶ Micrometer           (Telemetry)
```

## Key decisions (see docs/adr)
- Java 25, virtual threads for HTTP and match fan-out. JDK `HttpServer` instead of Spring: zero framework, fast start.
- Lucene in-memory for BM25 and filters; hard filters never enter ranking.
- Percolator-style matching: new listing is indexed, then each prefiltered saved query runs against it with global IDF.
  Scale path: Lucene Monitor / sharded query index when saved queries exceed ~100k.
- Semantic layer is a transparent concept-coverage score over the term graph (no embedding model). `EmbeddingPort` is the
  upgrade path.
- CQRS: writes go to Postgres (`SqlCatalog`, listing + transactional outbox in one txn); a relay publishes the outbox to Pub/Sub; the Lucene index is a projection (`projection.lag`, `outbox.pending`).
- floci-gcp emulates Pub/Sub and Firestore locally; production is Cloud Run + Cloud SQL + Pub/Sub + Firestore.
- Durable notification and sync alarms: see `specs/002-durable-notification-and-sync-alarm`.

## Test strategy
Unit (parser, ranking), architecture test (core has no adapter imports), eval gate (golden set), compose smoke test in CI.
