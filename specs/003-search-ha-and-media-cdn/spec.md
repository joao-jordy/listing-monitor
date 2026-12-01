# Feature Spec: Search cache, index high availability, media CDN

Status: design only (no code). Source: evaluation of Lucene caching/HA and ad media delivery.

## Problem
1. The Lucene index lives in one process: a restart means a cold rebuild and downtime, and read-heavy searches repeat work.
2. Ads carry images, audio and video. The prototype has no media path, and serving media through the app would waste its CPU and bandwidth.

## Functional requirements
- FR-1 Search results are cached with a TTL and invalidated when the index version changes; matching is never cached.
- FR-2 The search tier tolerates the loss of one instance: N replicas each build the index from the event stream and the catalog.
- FR-3 A new replica becomes ready only after its index bootstrap catches up with the catalog (readiness gate).
- FR-4 Matching and notification run once per (query, listing) even with N replicas (leader or durable dedupe key).
- FR-5 Media (image, audio, video) is uploaded directly to object storage with signed URLs and served through a CDN.
- FR-6 Listing events carry media references (URL, type, content hash), never the bytes. Lucene indexes text and metadata only.
- FR-7 Video is transcoded to streamable renditions (HLS/DASH); images get resized variants.

## Success criteria
- SC-1 Killing one replica causes no failed searches and no lost or duplicate notifications.
- SC-2 Cache hit ratio and search p95 are measured before and after; a shared cache is added only if the data justifies it.
- SC-3 Media bytes never pass through the app (verified by app egress metrics).
- SC-4 Cold-start time of a replica is measured and bounded (target set after the first measurement).

## Alternatives considered (GCP)
Managed Lucene: no first-party service. Closest: Elastic Cloud or OpenSearch (Lucene underneath, percolator for saved
searches); Vertex AI Search (managed, less ranking control, no alert percolation). Behind the `ListingIndex` port a
switch means rewriting the index adapter and re-implementing semantic scoring.

## Out of scope
Implementation, content moderation of media, DRM, live streaming.
