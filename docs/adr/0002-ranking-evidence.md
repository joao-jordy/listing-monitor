# ADR 0002: Ranking changes need offline evidence
**Decision**: rankers are versioned; the golden-set eval runs in CI and gates merges (V3 nDCG@10 and F1 not below V1). PRs show before/after via the Compare screen or `/api/compare`.
**Why**: relevance regressions are silent. Volume and precision matter as much as recall for alerts.
