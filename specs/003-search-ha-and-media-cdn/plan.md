# Plan: Search cache, index HA, media CDN

## Cache and HA
- Step 1: widen the in-process `TtlCache` in `SearchService` and key it by index version (cheap, no new infra).
- Step 2: run N Cloud Run instances. Each has its own Pub/Sub subscription (fan-out of every listing event to every replica)
  and builds its index at startup from the catalog (Postgres) before reporting ready.
- Step 3: only one replica should match and notify. Options: a shared subscription for the matching path (competing
  consumers) with the search index fed by a per-replica subscription; or a durable dedupe key (see 002).
- Step 4: Memorystore for Redis as a shared search cache only if measurements show repeated searches across instances.
- Rejected for now: managed Elastic/OpenSearch (more cost and a new adapter; revisit if the index outgrows memory).

## Media CDN
```
Client ─ upload (signed URL) ─▶ Cloud Storage bucket ─▶ Transcoder API / image resize ─▶ renditions
Client ◀─ media URL ─ Cloud CDN (external Application Load Balancer, backend bucket) ◀─ bucket
Listing event: { ..., media: [{url, type, hash}] } ─▶ catalog / index (metadata only)
```
- Content-hashed immutable filenames, long Cache-Control; signed URLs or cookies for private media.
- Alternative: Cloudflare or Fastly in front of the bucket for multi-provider CDN or image optimization.

## Test strategy
Chaos test (kill a replica under load, check search errors and notification counts), cache hit-ratio panel,
readiness gate test, signed-URL upload round trip.

## Future enhancement: Lucene Monitor (reverse search)
Today each listing runs one id-filtered Lucene search per surviving saved query, after reading all active queries from
Firestore. Lucene Monitor (`lucene-monitor`, same version as `lucene-core`) would register queries once and match each
listing as a one-document index, with a presearcher pruning candidates by query terms.
- Two-stage design: Monitor only decides which queries match (lexical + filters); `Ranking.evaluate` keeps scoring with
  global-IDF BM25, so negation guard, coverage gate, rankers and the golden-set gate are unchanged.
- Presearcher cannot prune range filters (price, km, bedrooms) or geo; they still run on the one-doc index. Geo may stay a Java post-filter.
- Risks: term-graph drift makes registered expansions stale; query sync across replicas; per-instance memory and warm-up.
- Decision: not now. Trigger is measured growth of matching time with query count (~10k+ queries). First do F01 (cache `active()`).
- Cheaper alternative: hand-rolled keyword-to-queries map (~100 lines), no analyzer parity.
