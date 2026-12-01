# Feature Spec: Listing Monitor (saved searches with instant, explainable alerts)

**Status**: prototype implemented | **Constitution**: v1.0.0

## Problem
Buyers miss time-sensitive listings because saved-search notifications are late and filters are rigid. Sellers wait longer
for a first inquiry.

## User stories
1. **Search in natural language.** As a buyer I type "used Toyota RAV4 under $15,000 with under 120,000 km near Toronto"
   and see the parsed filters as chips I can correct.
2. **Save and be alerted.** I save the search and get an in-app alert (push/email simulated) within seconds of a matching
   ad going live, with price, key specs, and why it matched.
3. **Understand and trust.** Alerts never match ads that contradict my intent ("no pets allowed" does not match
   "pet friendly").
4. **Manage.** I list and delete my saved searches; they persist across restarts.
5. **Evaluate rankers (team).** An engineer compares two ranker versions on the same query and on a golden set, seeing
   gained/lost hits and precision, recall, nDCG@10.

## Functional requirements
- FR-1 Parse text to hard filters (category, price, km, bedrooms, city+radius) and keywords. Cache parses.
- FR-2 Match each new listing against all active saved queries (Lucene BM25 + filters + semantic score).
- FR-3 Term graph expands keywords using seeds, listing text and saved-query logs.
- FR-4 Rankers are versioned (V1 baseline, V2 expansion, V3 semantic) and selectable per saved query.
- FR-5 Alerts are deduplicated per (query, listing) and stream to the UI via SSE.
- FR-6 Saved queries per user; Firestore adapter on GCP.
- FR-7 Listing events flow through a stream port (in-memory or Pub/Sub).

## Success criteria (measurable)
- SC-1 p95 post-to-alert under 60 s at simulated peak (prototype measured: tens of ms).
- SC-2 On the golden set: V3 average F1 above V1 and nDCG@10 not below V1 (CI gate).
- SC-3 Zero false alerts on negated-intent fixtures.
- SC-4 All flows visible on the Grafana dashboard.

## Out of scope
SMS/real push, image analysis, fraud models, French language handling, real Kijiji data.

## Assumptions
Listings arrive as events with lat/lon; one app instance (single in-memory index); LLM parser optional behind the
`QueryParser` port.
