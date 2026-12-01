# Tasks: Search cache, index HA, media CDN (all open)

- [ ] H01 Measure baseline: search p95, cache hit ratio, cold-start time of the index
- [ ] H02 Index-version cache key and wider TTL in SearchService
- [ ] H03 Index bootstrap from the catalog + readiness gate
- [ ] H04 Per-replica subscription for the index, competing consumers or durable dedupe for matching
- [ ] H05 Chaos test: kill a replica under load
- [ ] H06 Decide shared cache (Memorystore) from H01/H05 data
- [ ] M01 Media fields on the listing event and catalog schema
- [ ] M02 Signed-URL upload endpoint + bucket + Cloud CDN in Terraform
- [ ] M03 Transcoding and image variants pipeline

Future enhancement: Lucene Monitor for reverse search (do not start until the trigger is met)
- [ ] F01 Cache `SavedQueries.active()` in process, invalidated on save/delete/updateCriteria/enrichment (removes the per-event Firestore read; do this first)
- [ ] F02 Benchmark matching time vs query count (1k, 10k, 100k); trigger to continue: matching dominates `listing.handle.duration` or queries exceed ~10k
- [ ] F03 `QueryMatcher` port + `LuceneMonitorMatcher` adapter, two-stage: Monitor selects matching queries, `Ranking.evaluate` still scores with global-IDF BM25
- [ ] F04 Register/unregister hooks in SavedQueryService, startup load from Firestore, periodic re-register for term-graph drift
- [ ] F05 Query-change propagation to all replicas (Pub/Sub event or Firestore listener)
- [ ] F06 Equivalence test: Monitor path vs current path on the golden set and random listings
