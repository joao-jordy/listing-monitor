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
