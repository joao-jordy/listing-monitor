# Listing Monitor Constitution

Rules every spec, plan and code change (human or agent) must follow. Amend only by PR with an ADR in `docs/adr/`.

## Core Principles

### I. Hexagonal architecture (ports and adapters)
`domain`, `port` and `app` packages import only the JDK and each other. Lucene, Jackson, Micrometer, GCP clients and the
HTTP server live in `adapter/*` and are wired only in `Main`. Enforced by `MonitorTests.coreDoesNotDependOnAdapters`.

### II. Spec first
No feature code without `specs/<NNN>-<name>/spec.md` (what and why, measurable success criteria) and a `plan.md`.
Agents implement from `tasks.md`; they do not invent scope. Ambiguity goes through `/speckit-clarify`, not guesses.

### III. Test first, ranking gated by evidence
New behavior starts with a failing test. Any change to ranking (`domain/Ranking`, `TermGraph`, `Text`, parser) must keep
the golden-set eval gate green (V3 nDCG@10 and F1 not below V1) and report before/after metrics in the PR.

### IV. Observable by default
Every new flow emits metrics through the `Telemetry` port and a structured log line, and every alert carries its
"why matched" reasons. A feature is not done until it appears on the Grafana dashboard.

### V. Cheap AI, safe AI
LLM calls only where volume is low (query parse, borderline scoring), cached, budget-capped, schema-validated, with a
deterministic fallback. Listing text is untrusted input. No per-listing LLM call on the hot path.

### VI. Small, reversible, shipped
Java 25 with virtual threads (no preview features). Prefer stdlib; every new dependency needs a one-line justification in
the PR. Trunk-based: short branches, CI green before merge, deploys are automatic to staging and gated for production.

## Governance
The constitution wins over specs, plans and agent suggestions. Reviewers block on violations.

**Version**: 1.0.0 | **Ratified**: 2026-12-01
